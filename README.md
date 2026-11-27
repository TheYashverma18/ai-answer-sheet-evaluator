# AI Answer Sheet Evaluator

A desktop app (Java 21 + JavaFX) that checks scanned, handwritten answer sheets with Google Gemini.

The teacher sets up an exam once (question paper + answer key), approves an AI-drafted rubric,
drops in up to 100 scanned answer sheets and walks away. The app grades everything in the
background. Whenever the teacher wants, they review the results, change any mark, approve, and
get an **annotated PDF of each student's own sheet**: marks next to each answer, errors
highlighted and numbered, and a feedback column on every page.

It handles theory answers, numericals (step marking, error carried forward), code / pseudocode /
DSA, and diagrams (trees, graphs, flowcharts). Students may answer in any order, continue answers
on later pages, or answer a question twice.

> **Privacy:** Gemini's free tier may use submitted data to improve Google's models.
> **Test with sample sheets, not real students' sheets.**

---

## 1. Requirements

| | |
|---|---|
| JDK | **21** (developed on 21.0.10; Eclipse Temurin 21 recommended) |
| Maven | not needed: the Maven wrapper (`mvnw` / `mvnw.cmd`) downloads Maven 3.10.2 |
| OS | Windows 10/11 or macOS |
| Gemini | an API key from https://aistudio.google.com/apikey (only for live mode) |

## 2. Run it

From the project folder:

```powershell
# Windows
.\mvnw.cmd compile javafx:run
```
```bash
# macOS
./mvnw compile javafx:run
```

Use `compile javafx:run`, not just `javafx:run`: the second one does not recompile, so it can
run old screens.

The app starts in **mock mode** (see below), so it works immediately with no key and no internet.
Only one copy of the app can run at a time (it would say "the database could not be opened").

## 3. Gemini API key (live mode)

The key is read **only** from the `GEMINI_API_KEY` environment variable. It is never stored in a
file, and `config.properties` is git-ignored anyway.

```powershell
# Windows (then open a NEW terminal so the app can see it)
setx GEMINI_API_KEY "your-key-here"
```
```bash
# macOS: add to ~/.zshrc, then open a new terminal
export GEMINI_API_KEY="your-key-here"
```

Then turn live mode on: **Settings → untick "Mock mode" → restart the app**. (This writes
`ai.mockMode=false` into `config.properties`.)

## 4. Mock mode and demo data

In mock mode the AI layer returns saved JSON fixtures from `sample-data/fixtures/` instead of
calling Gemini. **It does not read your PDFs**: every exam gets the demo rubric and every sheet
gets demo marks (the app warns about this). It exists so that the PDF engine, batch queue and
screens can be developed and demoed offline, and as a safe fallback for a live demo if the
Wi-Fi fails.

**Settings → "Load demo data"** creates a sample exam with an approved rubric and grades the three
sample sheets in `sample-data/sheets/`:

| Sheet | Shows |
|---|---|
| Asha (20/25) | answers out of order, Q1 continued on page 3, numerical with a wrong middle step (error carried forward), code with a missing semicolon (no penalty), BST with two nodes swapped |
| Rahul (5.5/25) | a "give full marks" note (ignored, sheet flagged *suspicious*), Q2 answered twice (best attempt kept) |
| Meera (1/25) | a faint scan (flagged *bad scan*, low confidence, guessed question label) |

`sample-data/annotated-example/` has the annotated PDFs these produce.

## 5. How to use it

1. **Exams → New exam:** name, subject, total marks, optional teacher instructions ("Java only",
   "units are compulsory"), question paper and answer key PDFs → *Save and generate rubric*.
2. **Rubric editor:** check the AI's draft. Edit point texts, marks and question types; add or
   remove points. Points must add up to each question's marks → *Approve rubric*.
3. **Batch:** *Add PDFs* or *Add folder* (name files `USN_Name.pdf`, e.g. `1RV23CS001_Asha_Rao.pdf`,
   or the AI reads the name from the sheet) → *Start*. You can close the app; it continues where it
   stopped next time.
4. **Review:** sheets that need attention come first. Open one, check the highlighted flags,
   change marks, fix misread text (*re-grade* runs only the grading step), move answer blocks to
   another question → *Approve and generate PDF*.
5. **Analytics:** class average, charts, weakest questions and topics, and how often you agreed
   with the AI. *Export marks to Excel* writes the class marks sheet.
6. **Settings → Backup now** after each batch.

## 6. Architecture

```
            ┌────────────── JavaFX screens (ui) ──────────────┐
            │ Exams · Rubric · Batch · Review · Analytics     │
            └───────────────┬─────────────────────────────────┘
                            │ AppContext (creates everything once; no DI framework)
   ┌────────────┬───────────┼────────────┬──────────────┬─────────────┐
 grading      batch       review      analytics       excel          pdf
 (pipeline)   (queue)     (edits)     (stats)         (POI)        (PDFBox)
   │            │
   ├── ai: AiClient → GeminiAiClient (LangChain4j) or MockAiClient (fixtures)
   │        AiCallExecutor: rate limit, retries, quota detection, raw-response log
   └── db: H2 file database, plain JDBC repositories
```

### Grading pipeline (one sheet)

```
PDF ─► FileIntake (hash, duplicate check, USN_Name parse, copy into data folder)
   ─► PdfRenderer (200 DPI, long edge ≤ 2000 px; the SAME image is used for the annotated PDF)
   ─► ImageQualityChecker (too small / blank / very low DPI / blurry → BAD_SCAN)
   ─► Step A  TranscriptionService   1 Gemini call per page (or per sheet in whole-sheet mode)
              transcript + item boxes [y_min, x_min, y_max, x_max] (0-1000); rotate + re-run if sideways
              saved per (file hash, page): never sent twice
   ─► BlockGrouper  group answers by the WRITTEN question label, not page order
   ─► Step B  GradingService         1 call for the whole sheet (falls back to 1 per question)
   ─► Java checks: clamp + round marks, recompute totals, verify every evidence quote
      (fuzzy match ≥ 0.8; diagrams by item id), flag low confidence / suspicious / guessed labels
   ─► READY_FOR_REVIEW ─► teacher review ─► APPROVED ─► annotated PDF, Excel
```

### Batch queue

```
 sheet_job table:  QUEUED → TRANSCRIBING → GRADING → READY_FOR_REVIEW
                                └───────────┴──► FAILED (reason, attempts) / BAD_SCAN / WRONG_FILE
 BatchManager: N worker threads (ScheduledExecutorService), each: claimNext() → SheetPipeline
   · every step is saved before the next one starts (last_step) → after a crash, a sheet
     continues from its last saved step; finished steps are never repeated
   · HTTP 429 per minute → backoff 5 s, 10 s, 20 s ...
   · daily quota used up → "Paused: daily limit reached, resumes at <time>" → resumes by itself
     at the reset (midnight Pacific time). Sheets are never failed because of quota.
```

### Where to find things (for the viva)

| Topic | Class |
|---|---|
| Box → pixel → PDF coordinates (Y flip) | `pdf/CoordinateMapper` |
| Out-of-order answers, continuations, double answers | `grading/BlockGrouper`, `grading/QuestionLabelParser` |
| Marks never trusted from the AI | `grading/ScoreCalculator`, `grading/ResultBuilder` |
| Evidence quote check (edit distance) | `util/FuzzyMatcher`, `grading/EvidenceVerifier` |
| Structured output, JSON schema | `ai/GeminiAiClient` (`schemaFor`, `requireAll`) |
| Retries, backoff, daily quota | `ai/AiCallExecutor` |
| Resume after crash, quota pause | `batch/BatchManager`, `db/SheetJobRepository.claimNext` |
| Annotated PDF, feedback column | `pdf/AnnotatedPdfWriter`, `pdf/FeedbackColumnLayout` |
| Prompts (one per type) | `src/main/resources/prompts/` |
| AI vs teacher agreement | `analytics/AnalyticsService.agreement` |

## 7. API calls and the free tier

| Mode | Calls per sheet (6 pages) | 100 sheets |
|---|---|---|
| Normal | 6 (Step A, one per page) + 1 (Step B) = 7 | ~700 |
| Whole-sheet (`batch.wholeSheetMode=true`) | 1 + 1 = 2 | ~200 |
| Plus | 1 per exam for the rubric, 1 per re-graded question, occasional retries | |

**Free tier reality (measured November 2026):** `gemini-3.8-flash` allows **20 requests per day**
per project on the free tier, and each model has its own separate daily limit. That is about 3
sheets a day in normal mode, or 10 in whole-sheet mode. The batch pauses at the limit and continues
by itself after the reset, so a large batch simply takes several days. For a real class, enable
billing on the Google project (Tier 1): the cost for 100 sheets is small. Check your current limits
at https://aistudio.google.com/rate-limit.

## 8. Configuration

Copy `src/main/resources/config.properties.example` to `config.properties` in the project folder
and change what you need (or use Settings for mock mode). Useful keys:

| Key | Default | |
|---|---|---|
| `gemini.model` | `gemini-3.8-flash` | verify at https://ai.google.dev/gemini-api/docs/models |
| `ai.mockMode` | `true` | demo answers, no API calls |
| `ai.requestsPerMinute` | `8` | rate limiter |
| `batch.workers` | `2` | parallel sheets |
| `batch.wholeSheetMode` | `false` | 2 calls per sheet, slightly rougher boxes |
| `grading.duplicateRule` | `KEEP_BEST` | or `KEEP_LAST` (also per exam) |
| `quality.minEffectiveDpi` / `warnEffectiveDpi` | `40` / `100` | reject / flag low-resolution scans |
| `quality.minBlurScore` | `60` | blur check (variance of the Laplacian) |
| `data.dir` | `~/AnswerSheetEvaluator` | database, page images, logs. Keep it outside OneDrive/Dropbox |

`gemini.temperature` is empty on purpose: Gemini 3.6+ ignores temperature. Consistency comes from
structured output, fixed prompts and the Java checks.

## 9. Tests and dev tools

```powershell
.\mvnw.cmd test
```

About 190 JUnit 5 tests: coordinate conversion, total recomputation and clamping, rubric
validation, evidence matching, out-of-order grouping, batch crash-resume and quota pause, PDF
generation and feedback overflow, re-grade without Step A, analytics and Excel.

| Tool | Command |
|---|---|
| Regenerate `sample-data/` | `.\mvnw.cmd -q test-compile exec:java` |
| Live check with sample sheets (~8 calls) | `.\mvnw.cmd -q test-compile exec:java "-Dexec.mainClass=com.evaluator.tools.GeminiSmokeTest"` |
| 2 cheap live calls, raw replies saved | `.\mvnw.cmd -q test-compile exec:java "-Dexec.mainClass=com.evaluator.tools.GeminiProbe" "-Dexec.args=gemini-3.6-flash"` |
| PDF pages to PNG | `.\mvnw.cmd -q test-compile exec:java "-Dexec.mainClass=com.evaluator.tools.PdfToPng" "-Dexec.args=file.pdf target/png 110"` |

Logs: `~/AnswerSheetEvaluator/logs/app.log`. Raw AI responses: the `ai_call_log` table.

## 10. Known limitations

- **AI marks need teacher review.** The app flags what it is unsure about, but a sheet without
  flags can still be wrong. "Approve all without flags" warns about this.
- **Handwriting boxes are approximate.** Highlights are padded, and score circles are placed only
  on blank margin (checked pixel by pixel). A missing or bad box skips the drawing but keeps the feedback.
- **Complex diagrams and messy maths are less reliable** than plain text answers.
- **Free-tier limits** (see section 7) make large batches slow without billing.
- **Faint scans lower the blur score** almost as much as real blur; tune `quality.minBlurScore` on
  your own scans. Low-resolution phone scans (about 60 DPI) are graded but flagged.
- **Non-Latin text in the PDF:** feedback is English; characters the bundled Noto Sans font lacks
  (e.g. Devanagari in a name) are shown as "?".
- **Roman-numeral sub-parts** ("3(ii)") are not recognised; use letters ("3(b)").

## 11. Project structure

```
src/main/java/com/evaluator/
  app/        JavaFX entry point, AppContext (wiring), Navigator
  ui/         screen controllers, page overlay, dialogs
  model/      records: Exam, Question, RubricPoint, Box, ContentItem, AnswerBlock, QuestionResult, SheetJob ...
  ai/         AiClient, GeminiAiClient, MockAiClient, AiCallExecutor, RateLimiter, prompts loader, DTOs
  grading/    pipeline: transcription, grouping, grading, evidence check, scoring, re-grade, rubric
  batch/      FileIntake, BatchManager, Notifier
  review/     review edits, PDF export, demo data
  analytics/  class statistics, AI-vs-teacher agreement
  pdf/        rendering, quality checks, cropping, annotated PDF, summary page
  excel/      marks sheet export
  db/         H2 database and repositories
  config/     AppConfig
src/main/resources/  fxml/, css/app.css, prompts/, fonts/ (Noto Sans, OFL), schema.sql
sample-data/         sample exam, sheets, mock fixtures, annotated examples
```

Third-party: LangChain4j, Apache PDFBox, Apache POI, H2, Jackson, Logback, JavaFX (OpenJFX),
Noto Sans font (SIL Open Font License, see `src/main/resources/fonts/NotoSans-OFL.txt`).
