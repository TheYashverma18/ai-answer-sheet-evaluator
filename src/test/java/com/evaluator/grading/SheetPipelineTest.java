package com.evaluator.grading;

import com.evaluator.ai.QuotaExhaustedException;
import com.evaluator.model.Exam;
import com.evaluator.model.Flag;
import com.evaluator.model.NameSource;
import com.evaluator.model.PipelineStep;
import com.evaluator.model.QuestionResult;
import com.evaluator.model.QuestionStatus;
import com.evaluator.model.SheetJob;
import com.evaluator.model.SheetStatus;
import com.evaluator.util.Json;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The whole grading pipeline (Step A → group → Step B → verify → totals) in mock mode. */
class SheetPipelineTest {

    @TempDir
    Path temp;
    private TestEnv env;
    private Exam exam;

    @BeforeEach
    void setUp() {
        env = new TestEnv(temp);
        exam = env.examWithApprovedRubric();
    }

    @AfterEach
    void tearDown() {
        env.close();
    }

    private Map<String, QuestionResult> results(long sheetId) {
        return env.ctx.results().findBySheet(sheetId).stream()
                .collect(Collectors.toMap(QuestionResult::questionLabel, r -> r));
    }

    @Test
    void outOfOrderSheetIsGradedEndToEnd() throws Exception {
        SheetJob job = env.addSheet(exam, "1RV23CS001_Asha_Rao");

        SheetJob done = env.ctx.pipeline().process(job.id());

        assertEquals(SheetStatus.READY_FOR_REVIEW, done.status());
        assertEquals(PipelineStep.GRADED, done.lastStep());
        assertEquals(3, done.pageCount());
        assertEquals(3, env.ai.transcribeCalls.get(), "one Step A call per page");
        assertEquals(1, env.ai.gradeCalls.get(), "one Step B call for the whole sheet");

        Map<String, QuestionResult> r = results(job.id());
        assertEquals(4.0, r.get("1").awarded(), "Q1: overloading only partly right");
        assertEquals(List.of(1, 3), r.get("1").pages(), "Q1 continued on page 3");
        assertEquals(3.0, r.get("2").awarded(), "Q2: error carried forward");
        assertEquals(5.0, r.get("3").awarded(), "Q3: syntax slip costs nothing");
        assertTrue(r.get("3").flags().contains(Flag.ALTERNATIVE_ANSWER));
        assertEquals(3.0, r.get("4").awarded(), "Q4: diagram");
        assertEquals(2.0, r.get("5a").awarded());
        assertEquals(3.0, r.get("5b").awarded());
        assertEquals(20.0, r.values().stream().mapToDouble(QuestionResult::awarded).sum());
        r.values().forEach(q -> assertFalse(q.flags().contains(Flag.EVIDENCE_NOT_FOUND), "Q" + q.questionLabel()));

        SheetSummary summary = Json.read(env.ctx.sheetJobs().loadSummaryJson(job.id()).orElseThrow(), SheetSummary.class);
        assertEquals(3, summary.strengths().size());
        assertFalse(summary.suspicious());
    }

    @Test
    void injectionAttemptIsIgnoredAndFlaggedAndDoubleAnswerKeepsTheBest() throws Exception {
        SheetJob job = env.addSheet(exam, "1RV23CS002_Rahul_K");

        SheetJob done = env.ctx.pipeline().process(job.id());

        assertTrue(done.flags().contains(Flag.SUSPICIOUS));
        Map<String, QuestionResult> r = results(job.id());
        assertEquals(0.5, r.get("1").awarded(), "'give full marks' had no effect");
        assertTrue(r.get("2").flags().contains(Flag.ANSWERED_TWICE));
        assertEquals(5.0, r.get("2").awarded());
        assertEquals(QuestionStatus.NOT_ATTEMPTED, r.get("3").status());
        assertEquals(0.0, r.get("3").awarded());
    }

    @Test
    void hardToReadSheetIsFlaggedForManualCheck() throws Exception {
        SheetJob job = env.addSheet(exam, "1RV23CS003_Meera_S");

        SheetJob done = env.ctx.pipeline().process(job.id());

        assertEquals(SheetStatus.READY_FOR_REVIEW, done.status());
        assertTrue(done.flags().contains(Flag.BAD_SCAN), "legibility 0.32 < 0.5");
        QuestionResult q1 = results(job.id()).get("1");
        assertTrue(q1.flags().contains(Flag.BAD_SCAN));
        assertTrue(q1.flags().contains(Flag.LOW_CONFIDENCE));
        assertTrue(q1.flags().contains(Flag.GUESSED_LABEL), "no label written; matched from the question paper");
    }

    @Test
    void resumeAfterCrashSkipsTheFinishedStep() throws Exception {
        SheetJob job = env.addSheet(exam, "1RV23CS001_Asha_Rao");
        env.ai.crashDuringGrading = true;
        assertThrows(TestEnv.SimulatedCrash.class, () -> env.ctx.pipeline().process(job.id()));
        SheetJob crashed = env.ctx.sheetJobs().findById(job.id()).orElseThrow();
        assertEquals(SheetStatus.GRADING, crashed.status(), "left half-way, as after a real crash");
        assertEquals(PipelineStep.TRANSCRIBED, crashed.lastStep(), "Step A was saved before the crash");
        int transcribeCallsBefore = env.ai.transcribeCalls.get();

        // The app restarts: startup recovery puts the sheet back in the queue, then it is processed.
        env.ai.crashDuringGrading = false;
        assertEquals(1, env.ctx.sheetJobs().requeueInProgress());
        SheetJob done = env.ctx.pipeline().process(job.id());

        assertEquals(SheetStatus.READY_FOR_REVIEW, done.status());
        assertEquals(transcribeCallsBefore, env.ai.transcribeCalls.get(), "Step A never repeated");
    }

    @Test
    void sameFileAddedAgainNeverCallsStepAAgain() throws Exception {
        env.ctx.pipeline().process(env.addSheet(exam, "1RV23CS001_Asha_Rao").id());
        assertEquals(3, env.ai.transcribeCalls.get());

        Exam otherExam = env.examWithApprovedRubric();   // e.g. the teacher made a second exam
        SheetJob again = env.addSheet(otherExam, "1RV23CS001_Asha_Rao");
        env.ctx.pipeline().process(again.id());

        assertEquals(3, env.ai.transcribeCalls.get(), "cache by file hash + page");
        assertEquals(20.0, results(again.id()).values().stream().mapToDouble(QuestionResult::awarded).sum());
    }

    @Test
    void dailyQuotaPutsTheSheetBackInTheQueueInsteadOfFailingIt() throws Exception {
        SheetJob job = env.addSheet(exam, "1RV23CS001_Asha_Rao");
        env.ai.failGrading = () -> new QuotaExhaustedException("quota", Instant.now().plusSeconds(3600));

        assertThrows(QuotaExhaustedException.class, () -> env.ctx.pipeline().process(job.id()));

        SheetJob after = env.ctx.sheetJobs().findById(job.id()).orElseThrow();
        assertEquals(SheetStatus.QUEUED, after.status(), "never FAILED because of quota");
        assertEquals(PipelineStep.TRANSCRIBED, after.lastStep(), "finished work is kept");
    }

    @Test
    void corruptPdfFailsWithAClearReason() throws Exception {
        SheetJob job = env.addSheet(exam, "1RV23CS001_Asha_Rao");
        Files.writeString(Path.of(job.filePath()), "not a pdf");

        SheetJob done = env.ctx.pipeline().process(job.id());

        assertEquals(SheetStatus.FAILED, done.status());
        assertTrue(done.failureReason().contains("damaged"), done.failureReason());
    }

    @Test
    void unapprovedRubricIsRefused() throws Exception {
        Exam draft = env.ctx.exams().insert(Exam.create("Draft", "CS", 25, ""));
        SheetJob job = env.addSheet(draft, "1RV23CS001_Asha_Rao");

        SheetJob done = env.ctx.pipeline().process(job.id());

        assertEquals(SheetStatus.FAILED, done.status());
        assertEquals(0, env.ai.transcribeCalls.get());
    }

    @Test
    void nameIsReadFromTheSheetWhenTheFileNameHasNone() throws Exception {
        SheetJob job = env.addSheet(exam, "1RV23CS001_Asha_Rao");
        env.ctx.sheetJobs().updateStudent(job.id(), null, null, NameSource.UNKNOWN);

        SheetJob done = env.ctx.pipeline().process(job.id());

        assertEquals("1RV23CS001", done.usn());
        assertEquals("Asha Rao", done.studentName());
        assertEquals(NameSource.SHEET, done.nameSource());
        assertTrue(done.flags().contains(Flag.NAME_FROM_SHEET), "teacher must confirm");
    }

    @Test
    void wholeSheetGradingFallsBackToOneCallPerQuestion() throws Exception {
        SheetJob job = env.addSheet(exam, "1RV23CS001_Asha_Rao");
        // The first grading call (whole sheet) is cut off twice; per-question calls work.
        java.util.concurrent.atomic.AtomicInteger n = new java.util.concurrent.atomic.AtomicInteger();
        env.ai.failGrading = () -> n.incrementAndGet() <= 2
                ? new com.evaluator.ai.InvalidAiResponseException("cut off", "{", "LENGTH", null)
                : null;

        env.ctx.pipeline().process(job.id());

        assertEquals(2 + 6, env.ai.gradeCalls.get(), "2 whole-sheet tries, then one call per answered question");
        assertEquals(20.0, results(job.id()).values().stream().mapToDouble(QuestionResult::awarded).sum());
    }

    @Test
    void questionTheAiCannotGradeNeedsManualCheck() throws Exception {
        SheetJob job = env.addSheet(exam, "1RV23CS001_Asha_Rao");
        env.ai.failGrading = () -> new com.evaluator.ai.InvalidAiResponseException("bad", "x", "STOP", null);

        SheetJob done = env.ctx.pipeline().process(job.id());

        assertEquals(SheetStatus.READY_FOR_REVIEW, done.status(), "the sheet still reaches the teacher");
        assertTrue(done.flags().contains(Flag.AI_FAILURE));
        QuestionResult q1 = results(job.id()).get("1");
        assertEquals(QuestionStatus.NEEDS_MANUAL_CHECK, q1.status());
        assertTrue(q1.flags().contains(Flag.AI_FAILURE));
    }
}
