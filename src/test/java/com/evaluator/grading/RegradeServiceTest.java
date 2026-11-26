package com.evaluator.grading;

import com.evaluator.model.Exam;
import com.evaluator.model.QuestionResult;
import com.evaluator.model.SheetJob;
import com.evaluator.model.SheetStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Re-grading reuses saved transcripts: only Step B runs, never Step A. */
class RegradeServiceTest {

    @TempDir
    Path temp;
    private TestEnv env;
    private Exam exam;
    private SheetJob asha;
    private SheetJob rahul;

    @BeforeEach
    void setUp() throws Exception {
        env = new TestEnv(temp);
        exam = env.examWithApprovedRubric();
        asha = env.addSheet(exam, "1RV23CS001_Asha_Rao");
        rahul = env.addSheet(exam, "1RV23CS002_Rahul_K");
        env.ctx.pipeline().process(asha.id());
        env.ctx.pipeline().process(rahul.id());
    }

    @AfterEach
    void tearDown() {
        env.close();
    }

    @Test
    void rubricChangeSkipsSheetsTheTeacherAlreadyEditedWhenAsked() {
        env.ctx.sheetJobs().setTeacherEdited(asha.id(), true);   // teacher changed Asha's marks
        int transcribeBefore = env.ai.transcribeCalls.get();
        int gradeBefore = env.ai.gradeCalls.get();

        RegradeService.Report report = env.ctx.regradeService().regradeAfterRubricChange(exam.id(), Set.of("1"), true);

        assertEquals(1, report.regraded(), "only Rahul");
        assertEquals(1, report.skipped(), "Asha left alone");
        assertEquals(transcribeBefore, env.ai.transcribeCalls.get(), "Step A never re-runs");
        assertEquals(gradeBefore + 1, env.ai.gradeCalls.get());
    }

    @Test
    void rubricChangeCanOverwriteEverythingWhenTheTeacherAgrees() {
        env.ctx.sheetJobs().setTeacherEdited(asha.id(), true);
        env.ctx.sheetJobs().approve(rahul.id());
        int transcribeBefore = env.ai.transcribeCalls.get();

        assertEquals(2, env.ctx.regradeService().touchedSheets(exam.id()).size(), "both get a warning first");
        RegradeService.Report report = env.ctx.regradeService().regradeAfterRubricChange(exam.id(), Set.of("1"), false);

        assertEquals(2, report.regraded());
        assertEquals(0, report.skipped());
        assertEquals(transcribeBefore, env.ai.transcribeCalls.get(), "Step A never re-runs");
        assertEquals(SheetStatus.READY_FOR_REVIEW, env.ctx.sheetJobs().findById(rahul.id()).orElseThrow().status(),
                "an approved sheet whose marks changed must be approved again");
    }

    @Test
    void approvedSheetsCountAsTouched() {
        env.ctx.sheetJobs().approve(asha.id());

        RegradeService.Report report = env.ctx.regradeService().regradeAfterRubricChange(exam.id(), Set.of("2"), true);

        assertEquals(1, report.skipped());
        assertEquals(SheetStatus.APPROVED, env.ctx.sheetJobs().findById(asha.id()).orElseThrow().status());
    }

    @Test
    void fixingATranscriptRegradesOnlyThatQuestion() {
        int transcribeBefore = env.ai.transcribeCalls.get();

        QuestionResult q1 = env.ctx.regradeService().fixTranscriptAndRegrade(asha.id(), "p1-q1-i2",
                "Method overloading: same method name with different parameters in one class. It is decided at compile time.",
                "1");

        assertEquals("1", q1.questionLabel());
        assertEquals(transcribeBefore, env.ai.transcribeCalls.get(), "Step A never re-runs");
        // The corrected text is what grading now sees.
        String fixed = env.ctx.transcripts().findEdits(asha.id(),
                com.evaluator.db.TranscriptRepository.EditType.ITEM_TEXT).get("p1-q1-i2");
        assertTrue(fixed.contains("compile time"));
    }

    @Test
    void movingABlockToAnotherQuestionRegradesBoth() {
        // Pretend the "Q4" diagram block was really an answer to Q3 (block p2-b1 on Asha's page 2).
        env.ctx.regradeService().reassignBlockAndRegrade(asha.id(), "p2-b1", "4", "3");

        QuestionResult q4 = env.ctx.results().find(asha.id(), "4").orElseThrow();
        assertEquals(com.evaluator.model.QuestionStatus.NOT_ATTEMPTED, q4.status(), "Q4 lost its only block");
        assertEquals("3", env.ctx.gradingService()
                .blockAssignments(env.ctx.sheetJobs().findById(asha.id()).orElseThrow(), env.ctx.rubrics().load(exam.id()))
                .get("p2-b1"));
    }
}
