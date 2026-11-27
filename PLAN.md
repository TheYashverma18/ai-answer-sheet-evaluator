# AI Answer Sheet Evaluator: Build Plan

Status: **approved 2026-11-27; all 7 milestones built.** See README.md for how to run and use the app.
Changes found during the build: Gemini free tier is 20 requests/day per model (not "tens to hundreds");
JSON schema fields must be marked required for Gemini; low-DPI scans are flagged, not rejected.
All section 1 fixes and the defaults below are accepted. Kept JUnit 5.
Checked on 2026-11-27 against Maven Central and the Gemini API docs.
Project location: `C:\dev\answer-sheet-evaluator` (no spaces, outside OneDrive).

---

## 1. Things in the spec that don't work as written (please decide)

| # | Spec says | Problem | Proposed alternative |
|---|-----------|---------|----------------------|
| 1 | "Temperature 0" | Google's Gemini 3 migration guide says `temperature`, `top_p` and `top_k` are **deprecated and ignored** from Gemini 3.6 onwards, and future models will return HTTP 400 if you send them. The default model (`gemini-3.8-flash`) is affected. | Make `gemini.temperature` an optional config key that is **left empty by default** (not sent at all). If someone switches to an older model, they can set it to 0. We get consistency from: structured JSON output, fixed prompts, Java re-checking every number, and caching (a sheet is never graded twice unless asked). README will say AI marks can vary slightly between runs. |
| 2 | 100 sheets on the free tier | ~6 pages per sheet means ~7 calls per sheet, so **~700 calls for 100 sheets**. Google no longer publishes free-tier daily limits; they're shown per project in AI Studio, and Flash free tiers have recently been in the tens to low hundreds of requests per day. | The design already handles this: the batch auto-pauses on daily quota and resumes after the reset (midnight Pacific time, per the docs). Expect a 100-sheet batch to take **several days on the free tier**. Whole-sheet mode cuts it to ~200 calls. README gets a call-count table and a link to the AI Studio rate-limit page. |
| 3 | Tell the daily quota apart from the per-minute limit | Both come back as the same `429 RESOURCE_EXHAUSTED`. | Read the error body: if the quota ID mentions "PerDay", treat it as a daily quota. Fallback: if 429s continue after 5 backoffs (~10 min), treat it as a daily quota too. Both cases pause the batch and **never fail sheets**. |
| 4 | Reject pages "under ~1000 px on the short edge after rendering" | Rendering at 200 DPI **upscales** a low-resolution scan, so a blurry 72-DPI scan still renders at 1654 px and passes the check. A high-resolution but out-of-focus phone photo also passes. | Keep the rendered-size check, **also check the native resolution of the scanned image inside the PDF** (PDFBox can read it; effective DPI under ~100 → `BAD_SCAN`), and **add a blur score**: variance of the Laplacian on a downscaled grayscale page, below `quality.minBlurScore` → `BAD_SCAN`. Unit test with a sharp and a blurred sample image. |
| 5 | Structured output with records **and** store raw AI responses | LangChain4j's `AiServices` hides the raw JSON and the finish reason, so we can't log the raw response or detect cut-off output. | Call `ChatModel.chat(ChatRequest)` with a `ResponseFormat` JSON schema **generated from our Java records** (LangChain4j `JsonSchemas`), then map the JSON to records with Jackson. Gemini still enforces the schema (no free-text parsing). We keep the raw text for the DB, and `finishReason == MAX_TOKENS` triggers the "raise tokens, retry once" rule. |
| 6 | Evidence fuzzy match ≥ 0.8 | An evidence quote is a short fragment, so comparing it with the whole transcript always scores low. | Compare the quote with the **best-matching window** of the same length (normalised Levenshtein), first in the cited item IDs and then in the whole answer. ≥ 0.8 passes. |
| 7 | Mixed-language answers (Hindi/Kannada) | PDFBox's built-in fonts only cover Latin characters, and writing a Devanagari name or quote **throws an exception**. PDFBox also doesn't shape complex scripts properly. | Bundle Noto Sans (open font licence) for Latin text. Feedback is always English. Any characters the font can't draw (e.g., in student names or quoted evidence) are replaced with `?` instead of crashing. Known limitation in the README. |
| 8 | Backup "copies the H2 database file" | Copying an open H2 file can produce a corrupt copy. | Backup uses H2's `BACKUP TO 'file.zip'` command (safe while the app is running). Restore closes the DB, replaces the file, and reopens it. |
| 9 | (not in spec) Where the DB lives | OneDrive syncing an open H2 file causes lock errors and corruption. | The project lives in `C:\dev\answer-sheet-evaluator`, and the DB and page-image cache go in `~/AnswerSheetEvaluator/`. Configurable via `data.dir`. |
| 10 | Java 21 + "current stable JavaFX" | JavaFX 27 is the newest, but JavaFX 24+ needs JDK 22+ and JavaFX 25+ needs JDK 23+. | Use **JavaFX 21.0.13** (the LTS line that matches Java 21). |
| 11 | "JUnit 5" + "current stable versions" | The current stable line is JUnit **6.1.3**. JUnit 5's last version is 5.14.4. They use the same Jupiter API. | Use **JUnit 5.14.4**, as the spec says. Switching later only means changing one version number. |

---

## 2. Versions (from Maven Central, 2026-11-27)

| Library | Version | Note |
|---|---|---|
| JDK | **21** (LTS) | README pins Temurin 21. A JDK 21.0.10 is already installed on this machine. |
| Maven (via wrapper `mvnw`) | 3.10.2 | Maven isn't installed here; the wrapper downloads it. 4.0 is still an RC. |
| langchain4j + langchain4j-google-ai-gemini | 1.24.1 | |
| JavaFX (controls, fxml, swing) | 21.0.13 | `javafx-swing` turns rendered images into JavaFX images |
| javafx-maven-plugin | 0.0.8 | `mvn javafx:run` |
| Apache PDFBox | 3.0.8 | |
| Apache POI (poi-ooxml) | 6.0.0 | Java requirement gets confirmed in Milestone 1; fallback is 5.5.1 |
| H2 | 2.5.252 | |
| Jackson (databind, jsr310) | 2.23.0 | Same 2.x line LangChain4j uses (not Jackson 3) |
| JUnit Jupiter | 5.14.4 | see #11 |
| Logback classic (brings SLF4J 2.0.x) | 1.6.8 | |
| maven-compiler-plugin / surefire | 3.16.0 / 3.6.1 | |

**Gemini model default: `gemini-3.8-flash`.** It's stable, on the free tier, and supports image input, structured outputs and 65k output tokens.
Verify at https://ai.google.dev/gemini-api/docs/models and https://ai.google.dev/gemini-api/docs/pricing (Free Tier column).
Alternatives on the free tier: `gemini-3.6-flash`, `gemini-3.5-flash-lite` (cheaper, weaker).
Note: `gemini-2.5-flash` is deprecated and gets re-routed to 3.5 Flash-Lite from 2026-12-01, so don't use it.
Gemini 3.8 Flash does **not** support `thinking_level = minimal`. Thinking level is configurable and defaults to the model's own default.

---

## 3. Architecture

### Grading pipeline (one sheet)
```
PDF ──► FileIntake (hash, dedupe, USN_Name parse, corrupt/password check)
         │
         ▼
   PdfRenderer (200 DPI, long edge ≤ 2000 px, cached PNG per hash+page)
         │
   ImageQualityChecker ── too small / blank / low DPI ──► BAD_SCAN
         │
         ▼
 Step A  TranscriptionService ── 1 call per page (or 1 per sheet in whole-sheet mode)
         │  rotation ≠ 0 → rotate image, re-run once
         │  not an answer sheet → WRONG_FILE
         ▼  saved: page_transcript (cache key = file hash + page)
   BlockGrouper (group by question number, not page order; merge continuations;
                 detect second attempts; sub-parts; UNASSIGNED; not attempted)
         │
         ▼
 Step B  GradingService ── 1 call per sheet (fallback: 1 per question)
         │  rubric + type rules + transcript + answer crops + reference diagram
         ▼
   EvidenceVerifier (fuzzy quote check)  →  ScoreCalculator (clamp, 0.5 steps, totals)
         │
         ▼  saved: question_result, ai_call_log (raw JSON)
   READY_FOR_REVIEW ──► teacher review ──► APPROVED ──► AnnotatedPdfWriter / ExcelExporter
```

### Batch queue
```
          addFiles()                       startup: TRANSCRIBING/GRADING → QUEUED
              │                                        │
              ▼                                        ▼
   ┌────────────── sheet_job table (H2) ──────────────────┐
   │ QUEUED → TRANSCRIBING → GRADING → READY_FOR_REVIEW    │
   │                 └──────────┴──► FAILED (reason, attempts) │
   └───────────────────────────────────────────────────────┘
              ▲  claimNext() (atomic UPDATE)
              │
   ScheduledExecutorService ── N workers (default 2) ── each calls SheetPipeline
              │
          RateLimiter (RPM) ── 429 → exponential backoff
              │
          daily quota → BatchManager.pauseUntil(reset) → schedule auto-resume
```
Each step saves to the DB before the next one starts. `last_completed_step` means a restarted job skips finished work, and the transcript cache means re-adding a file never repeats Step A.

### Wiring
No DI framework. `AppContext` builds config → DB → repositories → services once at startup and hands them to controllers. That's easy to explain in the viva.

---

## 4. Package and class list

Root package: `com.evaluator`

**app**
- `Launcher`: plain `main()` that starts JavaFX (avoids module-path issues)
- `MainApp`: JavaFX `Application`, loads the main layout, global error handler
- `AppContext`: creates and holds config, DB, repositories and services
- `Navigator`: swaps the centre view when a sidebar button is clicked

**config**
- `AppConfig`: loads `config.properties` (defaults → file), typed getters, reads `GEMINI_API_KEY` from the environment only

**model** (records + enums)
- Enums: `QuestionType` (THEORY, NUMERICAL, CODE, DIAGRAM, MIXED), `ContentType` (TEXT, MATH, CODE, DIAGRAM, TABLE), `PointStatus` (FULL, PARTIAL, MISSING), `ErrorKind` (WRONG, MISSING), `LabelSource` (WRITTEN, GUESSED, UNASSIGNED), `SheetStatus`, `QuestionStatus` (GRADED, NOT_ATTEMPTED, NEEDS_MANUAL_CHECK), `Flag`, `DuplicateRule` (KEEP_BEST, KEEP_LAST)
- Records: `Exam`, `Question`, `RubricPoint`, `Rubric`, `Box`, `ContentItem`, `DiagramInfo`, `TableData`, `AnswerBlock`, `PageTranscript`, `GroupedAnswer`, `PointResult`, `AnswerError`, `QuestionResult`, `SheetResult`, `SheetJob`, `TeacherOverride`

**ai**
- `AiClient` (interface): `generateRubric`, `transcribePage`, `transcribeSheet`, `gradeSheet`, `gradeQuestion`
- `GeminiAiClient`: LangChain4j `GoogleAiGeminiChatModel`, images as `ImageContent`, JSON-schema response format
- `MockAiClient`: returns JSON fixtures from `sample-data/fixtures/`, no network
- `AiCallExecutor`: rate limit → call → classify errors → backoff / retry with more tokens → log raw response
- `RateLimiter`: sliding-window requests-per-minute, blocking `acquire()`
- `QuotaExhaustedException` (carries `resetAt`), `AiCallException`
- `PromptLoader`: reads `prompts/*.txt`, fills `{{placeholders}}`
- `ai.dto`: `RubricResponse`, `TranscriptionResponse`, `GradingResponse` (exactly the JSON shape Gemini returns, kept separate from the stored model)

**grading**
- `RubricService`: AI draft → teacher edits → validate → approve; crops reference diagrams from the key
- `RubricValidator`: points add up to max marks, marks > 0, 0.5 steps
- `QuestionLabelParser`: "Q3", "3.", "3)", "Ans 3", "3(a)", "Q3 contd." → question number, sub-part, continuation flag
- `BlockGrouper`: groups blocks by question across pages, continuation vs second attempt, sub-parts, unassigned, not attempted
- `TranscriptionService`: Step A
- `GradingService`: Step B (whole sheet, falls back to per question)
- `EvidenceVerifier`: fuzzy quote check; diagram evidence is checked against item IDs
- `ScoreCalculator`: clamp, round to 0.5, recompute totals, apply the duplicate rule
- `SheetPipeline`: runs one job from its last saved step to `READY_FOR_REVIEW`
- `RegradeService`: re-grade one question after a transcript fix or block reassignment; re-grade after a rubric change, with "skip teacher-edited sheets"

**batch**
- `FileIntake`: SHA-256 hash, duplicate file / duplicate USN detection, `USN_Name.pdf` parsing, corrupt/password-protected check
- `JobQueue`: DB-backed claim / requeue / reset-on-startup
- `BatchManager`: start, pause, resume, cancel, add files, quota pause with scheduled resume, progress events
- `BatchWorker`: claims a job and runs `SheetPipeline`
- `EtaEstimator`: moving average of seconds per sheet
- `Notifier`: `SystemTray` notification, falls back to an in-app banner

**pdf**
- `PdfRenderer`: page → `BufferedImage` at a target DPI, downscale, disk cache
- `ImageQualityChecker`: size, blank page (ink ratio), effective DPI of the embedded scan, blur score (variance of the Laplacian)
- `ImageCropper`: crop by `Box` with padding
- `CoordinateMapper`: **the** box → pixel → PDF (Y-flip) conversion
- `TextWrapper`: word wrap by font width
- `FeedbackColumnLayout`: places numbered entries at marker height without overlap, overflows to extra pages
- `AnnotatedPdfWriter`: page image + feedback column, score circles, highlights (alpha), underlines, markers, carets
- `SummaryPageWriter`: page 1 (totals table, strengths, improvements, teacher-changed note)
- `PdfFonts`: loads the bundled Noto Sans and replaces characters it can't draw

**excel**
- `ExcelExporter`: class marks sheet, styled and frozen header, auto-sized columns

**analytics** (added; not in the suggested structure)
- `AnalyticsService`: per-question averages, histogram, weakest questions, most-missed points, summary cards, AI-vs-teacher agreement
- `ClassStats`, `AgreementStats` (records)

**db**
- `Database`: H2 file connection, runs `schema.sql`, backup/restore
- `ExamRepository`, `RubricRepository`, `SheetJobRepository`, `TranscriptRepository`, `ResultRepository`, `OverrideRepository`, `AiCallLogRepository`, `AppStateRepository`

**ui** (one FXML + controller each)
- `MainLayoutController` (sidebar: Exams, Batch, Review, Analytics, Settings)
- `ExamListController`, `ExamSetupController`, `RubricEditorController`
- `BatchController`
- `ReviewInboxController`, `ReviewSheetController`, `PageOverlayView` (draws boxes over the page image)
- `AnalyticsController`
- `SettingsController` (backup/restore, output folder, mock-mode indicator)
- `Dialogs` (friendly errors and confirmations, never stack traces), `FxTasks` (runs work off the UI thread)

**util**
- `FileHasher`, `FuzzyMatcher`, `Json` (shared Jackson `ObjectMapper`), `FileNameParser`

**resources**
- `fxml/*.fxml`, `css/app.css`, `schema.sql`, `logback.xml` (logs to `~/AnswerSheetEvaluator/logs/`), `config.properties.example`, `fonts/NotoSans-*.ttf`
- `prompts/`: `system-grading.txt`, `rubric-generation.txt`, `transcription-page.txt`, `transcription-sheet.txt`, `grading-sheet.txt`, `grading-question.txt`, `type-theory.txt`, `type-numerical.txt`, `type-code.txt`, `type-diagram.txt`, `type-mixed.txt`

---

## 5. Database (H2, plain JDBC)

| Table | Purpose |
|---|---|
| `exam` | name, subject, total marks, instructions, paper/key paths, duplicate rule, rubric version, rubric approved |
| `question` | exam, number, sub-part, text, max marks, type, reference diagram (PNG path) |
| `rubric_point` | question, index, text, marks |
| `sheet_job` | exam, file path, file hash, USN, name (+ source), status, last completed step, attempts, failure reason, flags, teacher-edited, approved-at |
| `page_image` | file hash, page, cached PNG path, width, height, quality result |
| `page_transcript` | file hash, page, AI JSON (immutable cache) |
| `sheet_edit` | teacher transcript fixes and block → question reassignments |
| `question_result` | sheet, question, result JSON, AI marks, final marks, status, confidence, flags, rubric version |
| `teacher_override` | sheet, question, point, AI marks, teacher marks, time (feeds the agreement stats) |
| `ai_call_log` | sheet, call kind, model, raw response, finish reason, error, time |
| `app_state` | key/value (pausedUntil, tipShown, …) |

---

## 6. Config (`config.properties`, git-ignored; `config.properties.example` committed)

```
gemini.model=gemini-3.8-flash      # verify: ai.google.dev/gemini-api/docs/models
gemini.temperature=                # empty = not sent (ignored by Gemini 3.6+)
gemini.thinkingLevel=              # empty = model default
gemini.maxOutputTokens=8192
gemini.retryMaxOutputTokens=32768
ai.mockMode=true
ai.requestsPerMinute=8
ai.backoff.initialSeconds=5
ai.backoff.maxRetries=5
batch.maxSize=100
batch.workers=2
batch.wholeSheetMode=false
grading.duplicateRule=KEEP_BEST
grading.confidenceThreshold=0.6
grading.evidenceSimilarity=0.8
render.dpi=200
render.maxLongEdge=2000
quality.minShortEdgePx=1000
quality.minEffectiveDpi=100
quality.blurSampleLongEdge=1000    # page is downscaled to this before the blur check
quality.minBlurScore=60            # variance of Laplacian; lower = blurrier (tuned in M2 on real scans)
quality.legibilityThreshold=0.5
data.dir=${user.home}/AnswerSheetEvaluator
```

---

## 7. Milestones (each ends with: compiles, `mvnw test` passes, `mvnw javafx:run` opens)

1. **Skeleton**: Maven wrapper, `pom.xml`, `.gitignore`, config, all model records, H2 schema + repositories, `AiClient` + `MockAiClient` + fixtures, empty JavaFX shell with the sidebar.
2. **PDF engine**: render, quality checks, crop, `CoordinateMapper`, annotated writer, feedback column, summary page. **Checkpoint: I generate a sample annotated PDF from mock data for you to look at before going further.**
3. **Gemini**: `GeminiAiClient`, prompts, rubric generation, Step A, grouping, Step B, evidence verification, scoring, retry/quota handling. A live smoke test needs `GEMINI_API_KEY`; everything else stays testable in mock mode.
4. **Screens**: exam setup, rubric editor, review inbox, review screen (overlay, transcript edit, re-grade, question map, approve, PDF).
5. **Batch**: queue, workers, rate limiter, pause/resume/cancel, crash recovery, quota pause, ETA, notifications, retry failed.
6. **Excel + analytics** dashboard, including AI-vs-teacher agreement.
7. **README + polish**: architecture diagrams, setup, call-count table, limitations, free-tier data warning, backup/restore, CSS pass.

## 8. Tests (JUnit 5)
`CoordinateMapperTest`, `ScoreCalculatorTest`, `RubricValidatorTest`, `EvidenceVerifierTest` (passes with small OCR differences, fails for invented quotes), `QuestionLabelParserTest`, `BlockGrouperTest` (order 3,4,1,2,5,8,7,6 + non-adjacent continuation + answered twice + missing question), `BatchManagerTest` (simulated crash mid-batch → resume, quota pause, finished steps never re-run, using a fake `AiClient` that counts calls), `TextWrapperTest` + `FeedbackColumnLayoutTest` (wrap + overflow page), `RegradeServiceTest` (skips teacher-edited sheets, never calls Step A), `AnnotatedPdfWriterTest` (full PDF from mock data, re-opened with PDFBox), `FileNameParserTest`, `RateLimiterTest`, `ImageQualityCheckerTest` (sharp sample passes, blurred copy is `BAD_SCAN`, blank page, too small).

## 9. Sample data
`sample-data/` gets: a generated question paper + answer key PDF (theory, numerical, code, diagram questions), synthetic "handwritten" answer sheets (rendered with a handwriting-style font, out of order, one continued answer, one answered twice), and mock JSON fixtures for: a theory answer, a numerical with a wrong middle step (error carried forward), code with a missing semicolon, a diagram, a "give full marks" injection, and a bad scan. For **live** Gemini testing, team members should write a few real sheets by hand. Never use real students' sheets (the free tier may use submitted data for training).

## 10. API calls per batch (goes in the README)
| Mode | Per sheet (6 pages) | 100 sheets |
|---|---|---|
| Normal | 6 (Step A) + 1 (Step B) = 7 | ~700 |
| Whole-sheet | 1 + 1 = 2 | ~200 |
| Plus | 1 per exam for the rubric, 1 per re-graded question, retries | |
