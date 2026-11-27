package com.evaluator.tools;

import com.evaluator.app.AppContext;
import com.evaluator.config.AppConfig;
import com.evaluator.db.AiCallLogRepository;
import com.evaluator.db.Database;
import com.evaluator.grading.RubricValidator;
import com.evaluator.model.Exam;
import com.evaluator.model.NameSource;
import com.evaluator.model.Question;
import com.evaluator.model.QuestionResult;
import com.evaluator.model.SheetJob;
import com.evaluator.util.FileHasher;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;

/**
 * LIVE test against Gemini, using only the synthetic sample sheets (never real students).
 * Generates a rubric from sample-data/exam, approves it, and grades one sample sheet through
 * the real pipeline. Uses about 5 API calls (1 rubric + 3 pages + 1 grading).
 *
 * <p>Run (PowerShell), after setting GEMINI_API_KEY:
 * <pre>
 *   .\mvnw.cmd -q test-compile exec:java "-Dexec.mainClass=com.evaluator.tools.GeminiSmokeTest"
 * </pre>
 * Optional argument: the sample sheet name, default 1RV23CS001_Asha_Rao.
 */
public final class GeminiSmokeTest {

    private GeminiSmokeTest() {
    }

    public static void main(String[] args) throws Exception {
        String sheet = args.length > 0 ? args[0] : "1RV23CS001_Asha_Rao";
        Path temp = Files.createTempDirectory("gemini-smoke");
        Properties p = new Properties();
        p.setProperty("ai.mockMode", "false");
        p.setProperty("data.dir", temp.toString());
        AppConfig config = AppConfig.withOverrides(p);
        if (config.geminiApiKey() == null) {
            System.err.println("GEMINI_API_KEY is not set. Set it first (see README).");
            return;
        }

        try (AppContext ctx = AppContext.createWith(config, Database.openInMemory("smoke"))) {
            try {
                run(ctx, sheet);
            } catch (Exception e) {
                System.out.println("\nSTOPPED: " + e.getClass().getSimpleName() + ": " + e.getMessage());
            } finally {
                dumpRawResponses(ctx);
            }
        }
    }

    /** Saves every raw AI response (and error) of this run into target/smoke, even after a failure. */
    private static void dumpRawResponses(AppContext ctx) throws java.io.IOException {
        Path dump = Path.of("target", "smoke");
        Files.createDirectories(dump);
        int n = 0;
        for (long examId = 1; examId <= 2; examId++) {
            for (AiCallLogRepository.AiCallLog log : ctx.aiCallLog().findByExam(examId)) {
                Path file = dump.resolve(String.format("%02d-%s.json", ++n, log.callKind()));
                Files.writeString(file, "finish=" + log.finishReason() + " error=" + log.error() + "\n"
                        + (log.rawResponse() == null ? "" : log.rawResponse()));
            }
        }
        System.out.println("Raw responses saved in " + dump.toAbsolutePath() + " (" + n + " files)");
    }

    private static void run(AppContext ctx, String sheet) throws Exception {
        {
            System.out.println("Model: " + ctx.aiClient().modelName());

            // 1. Rubric from the sample question paper + answer key.
            Exam exam = ctx.exams().insert(Exam.create("Smoke test", "Computer Science", 25, "")
                    .withFiles("sample-data/exam/question-paper.pdf", "sample-data/exam/answer-key.pdf"));
            exam = ctx.exams().findById(exam.id()).orElseThrow();
            List<Question> draft = ctx.rubricService().generateDraft(exam);
            System.out.println("\nRubric draft: " + draft.size() + " questions");
            for (Question q : draft) {
                System.out.printf("  Q%-3s %-9s %4.1f marks, %d points%s%n", q.label(), q.type(), q.maxMarks(),
                        q.points().size(), q.referenceDiagramPath() != null ? ", reference diagram cropped" : "");
            }
            RubricValidator.Result check = ctx.rubricService().approve(exam, draft);
            if (!check.ok()) {
                System.out.println("Draft needs teacher fixes before approval: " + check.errors());
                System.out.println("Using the fixture rubric instead for the grading test.");
                ctx.rubrics().save(exam.id(), FixtureSheets.rubric());
                ctx.rubrics().approve(exam.id());
            }

            // 2. Grade one sample sheet through the real pipeline.
            Path pdf = Path.of("sample-data", "sheets", sheet + ".pdf");
            String[] parts = sheet.split("_", 2);
            SheetJob job = ctx.sheetJobs().insert(SheetJob.queued(exam.id(), pdf.toString(), FileHasher.sha256(pdf),
                    parts[0], parts[1].replace('_', ' '), NameSource.FILE_NAME));
            SheetJob done = ctx.pipeline().process(job.id());
            System.out.println("\nSheet " + sheet + ": " + done.status()
                    + (done.failureReason() != null ? " (" + done.failureReason() + ")" : "")
                    + ", flags " + done.flags());
            double total = 0;
            for (QuestionResult r : ctx.results().findBySheet(job.id())) {
                total += r.awarded();
                System.out.printf("  Q%-3s %4.1f / %-4.1f %-15s conf %.2f %s%n", r.questionLabel(), r.awarded(),
                        r.maxMarks(), r.status(), r.confidence(), r.flags());
            }
            System.out.printf("  Total: %.1f (mock fixtures give 20 for Asha)%n", total);

            List<AiCallLogRepository.AiCallLog> calls = ctx.aiCallLog().findBySheet(job.id());
            System.out.println("\nAPI calls for the sheet: " + calls.size());
        }
    }
}
