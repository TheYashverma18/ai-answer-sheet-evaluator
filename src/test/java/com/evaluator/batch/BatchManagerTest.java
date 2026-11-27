package com.evaluator.batch;

import com.evaluator.ai.QuotaExhaustedException;
import com.evaluator.grading.TestEnv;
import com.evaluator.model.Exam;
import com.evaluator.model.Flag;
import com.evaluator.model.PipelineStep;
import com.evaluator.model.SheetJob;
import com.evaluator.model.SheetStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The batch queue: workers, quota pause, crash recovery, no repeated steps, intake rules. */
class BatchManagerTest {

    private static final List<String> SAMPLES = List.of("1RV23CS001_Asha_Rao", "1RV23CS002_Rahul_K", "1RV23CS003_Meera_S");

    @TempDir
    Path temp;
    private TestEnv env;
    private Exam exam;
    private BatchManager batch;

    @BeforeEach
    void setUp() {
        env = new TestEnv(temp);
        exam = env.examWithApprovedRubric();
        batch = new BatchManager(env.ctx.sheetJobs(), env.ctx.pipeline(), env.ctx.appState(), 2, Clock.systemUTC());
    }

    @AfterEach
    void tearDown() {
        batch.close();
        env.close();
    }

    private FileIntake.Result addSamples() {
        List<Path> files = SAMPLES.stream().map(s -> Path.of("sample-data", "sheets", s + ".pdf")).toList();
        return new FileIntake(env.ctx.sheetJobs(), temp.resolve("data"), 100).add(exam.id(), files);
    }

    private static void waitUntil(BooleanSupplier condition) throws InterruptedException {
        long end = System.currentTimeMillis() + 30_000;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > end) {
                throw new AssertionError("timed out");
            }
            Thread.sleep(50);
        }
    }

    @Test
    void wholeBatchRunsInTheBackgroundToReadyForReview() throws Exception {
        addSamples();
        CountDownLatch finished = new CountDownLatch(1);
        batch.addFinishListener(id -> finished.countDown());

        batch.start(exam.id());

        assertTrue(finished.await(30, TimeUnit.SECONDS), "batch should finish");
        env.ctx.sheetJobs().findByExam(exam.id()).forEach(j ->
                assertEquals(SheetStatus.READY_FOR_REVIEW, j.status(), j.displayName()));
        BatchManager.Progress p = batch.progress(exam.id());
        assertEquals(3, p.done());
        assertEquals(3, p.total());
        assertEquals(BatchManager.State.IDLE, batch.state());
        assertEquals(3 + 2 + 1, env.ai.transcribeCalls.get(), "one Step A call per page (3 + 2 + 1 pages)");
    }

    @Test
    void dailyQuotaPausesTheBatchAndNeverFailsSheets() throws Exception {
        addSamples();
        Instant reset = Instant.now().plusSeconds(3600);
        env.ai.failGrading = () -> new QuotaExhaustedException("quota", reset);

        batch.start(exam.id());
        waitUntil(() -> batch.state() == BatchManager.State.QUOTA_PAUSED);
        waitUntil(() -> batch.progress(exam.id()).working() == 0);

        BatchManager.Progress p = batch.progress(exam.id());
        assertEquals(reset, p.resumeAt(), "shows when it resumes");
        assertEquals(0, p.failed(), "never FAILED because of quota");
        assertTrue(env.ctx.sheetJobs().findByExam(exam.id()).stream().allMatch(j -> j.status() == SheetStatus.QUEUED));
        assertEquals(reset.toString(), env.ctx.appState().get("batch.pausedUntil").orElseThrow(), "survives a restart");
    }

    @Test
    void quotaPauseResumesByItselfAfterTheReset() throws Exception {
        addSamples();
        // The quota "resets" 300 ms after the first failure.
        java.util.concurrent.atomic.AtomicBoolean quotaUsedUp = new java.util.concurrent.atomic.AtomicBoolean(true);
        env.ai.failGrading = () -> quotaUsedUp.getAndSet(false)
                ? new QuotaExhaustedException("quota", Instant.now().plusMillis(300)) : null;
        CountDownLatch finished = new CountDownLatch(1);
        batch.addFinishListener(id -> finished.countDown());

        batch.start(exam.id());

        assertTrue(finished.await(30, TimeUnit.SECONDS), "resumed and finished without a click");
        env.ctx.sheetJobs().findByExam(exam.id()).forEach(j -> assertEquals(SheetStatus.READY_FOR_REVIEW, j.status()));
    }

    @Test
    void afterACrashTheBatchContinuesAndNeverRepeatsFinishedSteps() throws Exception {
        addSamples();
        SheetJob asha = env.ctx.sheetJobs().findByExam(exam.id()).get(0);
        // Asha's Step A finishes, then the app "dies" during Step B.
        env.ai.crashDuringGrading = true;
        assertThrows(TestEnv.SimulatedCrash.class, () -> env.ctx.pipeline().process(asha.id()));
        env.ai.crashDuringGrading = false;
        assertEquals(PipelineStep.TRANSCRIBED, env.ctx.sheetJobs().findById(asha.id()).orElseThrow().lastStep());
        int transcribeCallsBeforeRestart = env.ai.transcribeCalls.get();   // Asha's 3 pages

        // "Restart": the batch was running, so restoreAfterRestart continues it.
        env.ctx.appState().put("batch.examId", String.valueOf(exam.id()));
        env.ctx.sheetJobs().requeueInProgress();
        CountDownLatch finished = new CountDownLatch(1);
        batch.addFinishListener(id -> finished.countDown());
        batch.restoreAfterRestart();

        assertTrue(finished.await(30, TimeUnit.SECONDS));
        assertEquals(transcribeCallsBeforeRestart + 2 + 1, env.ai.transcribeCalls.get(),
                "only Rahul's 2 and Meera's 1 page were transcribed after the restart; Asha's Step A was not repeated");
        assertEquals(SheetStatus.READY_FOR_REVIEW, env.ctx.sheetJobs().findById(asha.id()).orElseThrow().status());
    }

    @Test
    void cancelMarksWaitingSheetsCancelledAndRetryQueuesThemAgain() throws Exception {
        addSamples();
        env.ai.failGrading = () -> new QuotaExhaustedException("quota", Instant.now().plusSeconds(3600));
        batch.start(exam.id());
        waitUntil(() -> batch.state() == BatchManager.State.QUOTA_PAUSED);
        waitUntil(() -> batch.progress(exam.id()).working() == 0);

        batch.cancel();

        assertTrue(env.ctx.sheetJobs().findByExam(exam.id()).stream().allMatch(j -> j.status() == SheetStatus.CANCELLED));
        batch.retryAllFailed(exam.id());
        assertTrue(env.ctx.sheetJobs().findByExam(exam.id()).stream().allMatch(j -> j.status() == SheetStatus.QUEUED));
    }

    @Test
    void intakeSkipsDuplicatesFlagsSameUsnAndReadsNamesFromFileNames() throws Exception {
        FileIntake.Result first = addSamples();
        assertEquals(3, first.added().size());
        assertEquals("Asha Rao", first.added().get(0).studentName());
        assertEquals("1RV23CS001", first.added().get(0).usn());

        // Same files again: all skipped.
        FileIntake.Result again = addSamples();
        assertEquals(0, again.added().size());
        assertEquals(3, again.skipped().size());
        assertTrue(again.skipped().get(0).contains("already added"));

        // A different file with Asha's USN: kept, and both flagged.
        Path other = temp.resolve("1RV23CS001_Asha_R.pdf");
        Files.copy(Path.of("sample-data/sheets/1RV23CS003_Meera_S.pdf"), other);
        Files.writeString(other, "\n% different scan\n", java.nio.file.StandardOpenOption.APPEND);   // new hash
        new FileIntake(env.ctx.sheetJobs(), temp.resolve("data"), 100).add(exam.id(), List.of(other));
        List<SheetJob> ashas = env.ctx.sheetJobs().findByUsn(exam.id(), "1RV23CS001");
        assertEquals(2, ashas.size());
        ashas.forEach(j -> assertTrue(j.flags().contains(Flag.DUPLICATE_USN)));
    }

    @Test
    void intakeRespectsTheMaximumBatchSize() {
        List<Path> files = SAMPLES.stream().map(s -> Path.of("sample-data", "sheets", s + ".pdf")).toList();

        FileIntake.Result r = new FileIntake(env.ctx.sheetJobs(), temp.resolve("data"), 2).add(exam.id(), files);

        assertEquals(2, r.added().size());
        assertTrue(r.skipped().get(0).contains("limit"));
        assertTrue(Files.exists(Path.of(r.added().get(0).filePath())), "the PDF was copied into the data folder");
        assertTrue(r.added().get(0).filePath().startsWith(temp.resolve("data").toString()));
    }
}
