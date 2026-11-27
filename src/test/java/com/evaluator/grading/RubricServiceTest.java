package com.evaluator.grading;

import com.evaluator.model.Exam;
import com.evaluator.model.Question;
import com.evaluator.model.QuestionType;
import com.evaluator.model.RubricPoint;
import com.evaluator.tools.FixtureSheets;
import com.evaluator.util.FileNameParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RubricServiceTest {

    @TempDir
    Path temp;
    private TestEnv env;

    @BeforeEach
    void setUp() {
        env = new TestEnv(temp);
    }

    @AfterEach
    void tearDown() {
        env.close();
    }

    @Test
    void draftIsGeneratedFromThePaperAndKeyWithTheReferenceDiagramCropped() throws Exception {
        Exam exam = env.ctx.exams().insert(Exam.create("T", "CS", 25, "")
                .withFiles("sample-data/exam/question-paper.pdf", "sample-data/exam/answer-key.pdf"));

        List<Question> draft = env.ctx.rubricService().generateDraft(env.ctx.exams().findById(exam.id()).orElseThrow());

        assertEquals(6, draft.size());
        Question q4 = draft.stream().filter(q -> q.label().equals("4")).findFirst().orElseThrow();
        assertTrue(q4.referenceDiagramPath() != null && Files.isRegularFile(Path.of(q4.referenceDiagramPath())),
                "the BST from page 2 of the key was cropped");
        assertFalse(env.ctx.exams().findById(exam.id()).orElseThrow().rubricApproved(), "a draft isn't approved");
        assertEquals(1, env.ai.rubricCalls.get());
    }

    @Test
    void approvalStoresASnapshotAndADraftSaveUnapproves() {
        Exam exam = env.examWithApprovedRubric();
        List<Question> rubric = FixtureSheets.rubric();
        env.ctx.rubricService().approve(exam, rubric);

        assertEquals(rubric, env.ctx.rubricService().lastApproved(exam.id()));

        env.ctx.rubricService().saveDraft(exam, rubric.subList(0, 2));
        assertFalse(env.ctx.exams().findById(exam.id()).orElseThrow().rubricApproved(),
                "no sheet is graded with unapproved edits");
        assertEquals(rubric, env.ctx.rubricService().lastApproved(exam.id()), "snapshot is the last APPROVED version");
    }

    @Test
    void invalidRubricIsNotApproved() {
        Exam exam = env.ctx.exams().insert(Exam.create("T", "CS", 5, ""));
        List<Question> bad = List.of(new Question("1", "", "Q", 5, QuestionType.THEORY,
                List.of(new RubricPoint("only 3", 3)), null));

        RubricValidator.Result r = env.ctx.rubricService().approve(exam, bad);

        assertFalse(r.ok());
        assertFalse(env.ctx.exams().findById(exam.id()).orElseThrow().rubricApproved());
    }

    @Test
    void changedQuestionsAreDetected() {
        List<Question> before = FixtureSheets.rubric();
        List<Question> after = new ArrayList<>(before);
        Question q1 = before.get(0);
        // Q1: move half a mark between points. Q5b unchanged. New Q6 added.
        after.set(0, new Question(q1.number(), q1.subPart(), q1.text(), q1.maxMarks(), q1.type(), List.of(
                new RubricPoint("Definition", 1.5), new RubricPoint("Overloading", 1),
                new RubricPoint("Overriding", 1.5), new RubricPoint("Example", 1)), null));
        after.add(new Question("6", "", "New", 2, QuestionType.THEORY, List.of(new RubricPoint("p", 2)), null));

        assertEquals(Set.of("1", "6"), RubricService.changedLabels(before, after));
        assertTrue(RubricService.changedLabels(before, before).isEmpty());
    }

    @Test
    void fileNamesInUsnNameFormatAreParsed() {
        assertEquals(new FileNameParser.Student("1RV23CS001", "Asha Rao"),
                FileNameParser.parse("1RV23CS001_Asha_Rao.pdf").orElseThrow());
        assertEquals(new FileNameParser.Student("4SF22IS045", "K Rahul"),
                FileNameParser.parse("4sf22is045 K Rahul.PDF").orElseThrow());
        assertTrue(FileNameParser.parse("scan0001.pdf").isEmpty(), "no name part");
        assertTrue(FileNameParser.parse("Asha_Rao.pdf").isEmpty(), "no USN (needs a digit)");
        assertTrue(FileNameParser.parse("12_34.pdf").isEmpty(), "name must contain letters");
    }
}
