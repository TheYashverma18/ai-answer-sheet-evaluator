package com.evaluator.grading;

import com.evaluator.ai.AiClient;
import com.evaluator.ai.AiResult;
import com.evaluator.ai.MockAiClient;
import com.evaluator.ai.dto.GradingResponse;
import com.evaluator.ai.dto.RubricResponse;
import com.evaluator.ai.dto.TranscriptionResponse;
import com.evaluator.app.AppContext;
import com.evaluator.config.AppConfig;
import com.evaluator.db.Database;
import com.evaluator.model.Exam;
import com.evaluator.model.NameSource;
import com.evaluator.model.SheetJob;
import com.evaluator.tools.FixtureSheets;
import com.evaluator.util.FileHasher;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * A complete app (all services) on an in-memory database and a temporary data folder, with a
 * fake AI that counts calls and can be told to fail. Used by the pipeline and re-grade tests.
 */
public final class TestEnv implements AutoCloseable {

    /** Mock AI that counts calls per kind and can throw on demand. */
    public static final class CountingAi implements AiClient {
        public final MockAiClient mock = new MockAiClient(FixtureSheets.FIXTURES, 0);
        public final AtomicInteger rubricCalls = new AtomicInteger();
        public final AtomicInteger transcribeCalls = new AtomicInteger();
        public final AtomicInteger gradeCalls = new AtomicInteger();
        public volatile Supplier<RuntimeException> failGrading;
        public volatile Supplier<RuntimeException> failTranscription;
        /** Simulates the app dying mid-call: an Error escapes every catch block, like a power cut. */
        public volatile boolean crashDuringGrading;

        @Override
        public AiResult<RubricResponse> generateRubric(RubricRequest r) {
            rubricCalls.incrementAndGet();
            return mock.generateRubric(r);
        }

        @Override
        public AiResult<TranscriptionResponse> transcribe(TranscriptionRequest r) {
            transcribeCalls.incrementAndGet();
            if (failTranscription != null) {
                throw failTranscription.get();
            }
            return mock.transcribe(r);
        }

        @Override
        public AiResult<GradingResponse> grade(GradingRequest r) {
            gradeCalls.incrementAndGet();
            if (crashDuringGrading) {
                throw new SimulatedCrash();
            }
            RuntimeException failure = failGrading == null ? null : failGrading.get();
            if (failure != null) {
                throw failure;   // a supplier returning null means "don't fail this time"
            }
            return mock.grade(r);
        }

        @Override
        public String modelName() {
            return "mock";
        }
    }

    /** Thrown to imitate the process dying; not an Exception, so nothing catches it. */
    public static final class SimulatedCrash extends Error {
        public SimulatedCrash() {
            super("simulated crash");
        }
    }

    public final Path dataDir;
    public final CountingAi ai = new CountingAi();
    public final AppContext ctx;

    public TestEnv(Path tempDir) {
        this.dataDir = tempDir;
        Properties p = new Properties();
        p.setProperty("data.dir", tempDir.resolve("data").toString());
        p.setProperty("ai.mockDelayMs", "0");
        p.setProperty("ai.mockMode", "true");   // tests never call the real API
        p.setProperty("ai.backoff.initialSeconds", "0");
        this.ctx = AppContext.createWith(AppConfig.withOverrides(p),
                Database.openInMemory("env-" + UUID.randomUUID()), ai);
    }

    /** An exam with the fixture rubric, approved. */
    public Exam examWithApprovedRubric() {
        Exam exam = ctx.exams().insert(Exam.create("Internal Test 1", "Computer Science", 25, "Java only"));
        ctx.rubrics().save(exam.id(), FixtureSheets.rubric());
        ctx.rubrics().approve(exam.id());
        return ctx.exams().findById(exam.id()).orElseThrow();
    }

    /** Copies a sample sheet PDF into the temp folder and queues it. */
    public SheetJob addSheet(Exam exam, String sheetKey) throws IOException {
        Path source = Path.of("sample-data", "sheets", sheetKey + ".pdf");
        Path copy = dataDir.resolve("in").resolve(sheetKey + ".pdf");
        Files.createDirectories(copy.getParent());
        Files.copy(source, copy, StandardCopyOption.REPLACE_EXISTING);
        String[] parts = sheetKey.split("_", 2);
        return ctx.sheetJobs().insert(SheetJob.queued(exam.id(), copy.toString(), FileHasher.sha256(copy),
                parts[0], parts[1].replace('_', ' '), NameSource.FILE_NAME));
    }

    @Override
    public void close() {
        ctx.close();
    }
}
