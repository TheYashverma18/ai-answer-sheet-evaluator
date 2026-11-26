package com.evaluator.grading;

import com.evaluator.model.AnswerAttempt;
import com.evaluator.model.AnswerBlock;
import com.evaluator.model.Box;
import com.evaluator.model.ContentItem;
import com.evaluator.model.ContentType;
import com.evaluator.model.Flag;
import com.evaluator.model.GroupedAnswer;
import com.evaluator.model.LabelSource;
import com.evaluator.model.PageTranscript;
import com.evaluator.model.Question;
import com.evaluator.model.QuestionType;
import com.evaluator.model.Rubric;
import com.evaluator.model.RubricPoint;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BlockGrouperTest {

    private final BlockGrouper grouper = new BlockGrouper();

    // ---- helpers to build fake transcripts --------------------------------------------------

    private static Rubric rubric(String... labels) {
        List<Question> qs = new ArrayList<>();
        for (String l : labels) {
            String number = l.replaceAll("[a-z]", "");
            String sub = l.replaceAll("[0-9]", "");
            qs.add(new Question(number, sub, "Question " + l, 5, QuestionType.THEORY,
                    List.of(new RubricPoint("point", 5)), null));
        }
        return new Rubric(1, 1, true, qs);
    }

    /** A block at a given height (0..1000) on a page, with one text item. */
    private static AnswerBlock block(String id, int page, int top, String written) {
        return block(id, page, top, written, "", LabelSource.WRITTEN, false);
    }

    private static AnswerBlock block(String id, int page, int top, String written, String guess,
                                     LabelSource source, boolean continuation) {
        ContentItem item = new ContentItem(id + "-i1", ContentType.TEXT, new Box(top, 100, top + 50, 900),
                "answer text of " + id, null, null, List.of());
        return new AnswerBlock(id, page, written, guess, source, 0.9, continuation, List.of(item));
    }

    private static PageTranscript page(int no, AnswerBlock... blocks) {
        return new PageTranscript(no, 0, 0.9, true, null, null, List.of(blocks));
    }

    private static List<String> blockIds(AnswerAttempt attempt) {
        return attempt.blocks().stream().map(AnswerBlock::id).toList();
    }

    // ---- the spec's out-of-order scenario ----------------------------------------------------

    /**
     * Answer order on the sheet: 3, 4, 1, 2, 5, 8, 7, 6.
     * Q1 is continued on page 4 (not the next page), Q2 is answered twice, Q9 is missing.
     */
    @Test
    void outOfOrderSheetIsGroupedByWrittenLabel() {
        Rubric rubric = rubric("1", "2", "3", "4", "5", "6", "7", "8", "9");
        List<PageTranscript> pages = List.of(
                page(1, block("q3", 1, 100, "Q3"), block("q4", 1, 500, "4.")),
                page(2, block("q1", 2, 100, "Ans 1"), block("q2a", 2, 600, "Q2")),
                page(3, block("q5", 3, 100, "5)"), block("q8", 3, 500, "Q8")),
                page(4, block("q7", 4, 100, "Q7"), block("q1c", 4, 400, "Q1 contd."), block("q6", 4, 700, "Q6")),
                page(5, block("q2b", 5, 100, "Q2")));

        BlockGrouper.Grouping g = grouper.group(pages, rubric, Map.of());

        // Rubric order, whatever order the student used.
        assertEquals(List.of("1", "2", "3", "4", "5", "6", "7", "8", "9"), List.copyOf(g.answers().keySet()));

        // Q1 continued on a non-adjacent page: ONE attempt, both blocks, in page order.
        GroupedAnswer q1 = g.answers().get("1");
        assertEquals(1, q1.attempts().size());
        assertEquals(List.of("q1", "q1c"), blockIds(q1.attempts().get(0)));
        assertEquals(List.of(2, 4), q1.attempts().get(0).pages());

        // Q2 written twice without "contd.": two separate attempts, flagged.
        GroupedAnswer q2 = g.answers().get("2");
        assertTrue(q2.answeredTwice());
        assertEquals(List.of("q2a"), blockIds(q2.attempts().get(0)));
        assertEquals(List.of("q2b"), blockIds(q2.attempts().get(1)));
        assertTrue(g.flagsFor("2").contains(Flag.ANSWERED_TWICE));

        // Every other question found once.
        for (String label : List.of("3", "4", "5", "6", "7", "8")) {
            assertEquals(1, g.answers().get(label).attempts().size(), "Q" + label);
        }

        // Q9 never answered.
        assertTrue(g.answers().get("9").notAttempted());
        assertTrue(g.unassigned().isEmpty());
        assertEquals("1", g.blockQuestions().get("q1c"));
    }

    // ---- other rules ---------------------------------------------------------------------------

    @Test
    void subPartsAreSeparateQuestionsEvenWhenWrittenOutOfOrder() {
        Rubric rubric = rubric("5a", "5b");
        List<PageTranscript> pages = List.of(page(3, block("b", 3, 100, "5(b)"), block("a", 3, 400, "5(a)")));

        BlockGrouper.Grouping g = grouper.group(pages, rubric, Map.of());

        assertEquals(List.of("a"), blockIds(g.answers().get("5a").attempts().get(0)));
        assertEquals(List.of("b"), blockIds(g.answers().get("5b").attempts().get(0)));
        assertFalse(g.answers().get("5a").answeredTwice());
    }

    @Test
    void blockLabelledOnlyWithTheMainNumberGoesToEverySubPart() {
        Rubric rubric = rubric("5a", "5b");
        List<PageTranscript> pages = List.of(page(1, block("q5", 1, 100, "Q5")));

        BlockGrouper.Grouping g = grouper.group(pages, rubric, Map.of());

        assertEquals(List.of("q5"), blockIds(g.answers().get("5a").attempts().get(0)));
        assertEquals(List.of("q5"), blockIds(g.answers().get("5b").attempts().get(0)));
    }

    @Test
    void missingLabelUsesTheAiGuessAndIsFlagged() {
        Rubric rubric = rubric("1", "2", "3");
        List<PageTranscript> pages = List.of(page(1,
                block("x", 1, 100, "", "3", LabelSource.GUESSED, false)));

        BlockGrouper.Grouping g = grouper.group(pages, rubric, Map.of());

        assertEquals(List.of("x"), blockIds(g.answers().get("3").attempts().get(0)));
        assertTrue(g.flagsFor("3").contains(Flag.GUESSED_LABEL));
    }

    @Test
    void clearlyWrittenLabelBeatsTheAiGuess() {
        Rubric rubric = rubric("1", "2", "3");
        List<PageTranscript> pages = List.of(page(1,
                block("x", 1, 100, "Q2", "3", LabelSource.WRITTEN, false)));

        BlockGrouper.Grouping g = grouper.group(pages, rubric, Map.of());

        assertFalse(g.answers().get("2").notAttempted(), "the question paper never overrides a written label");
        assertTrue(g.answers().get("3").notAttempted());
    }

    @Test
    void undecidableBlockIsUnassigned() {
        Rubric rubric = rubric("1", "2");
        List<PageTranscript> pages = List.of(page(1, block("x", 1, 100, "", "", LabelSource.UNASSIGNED, false)));

        BlockGrouper.Grouping g = grouper.group(pages, rubric, Map.of());

        assertEquals(1, g.unassigned().size());
        assertTrue(g.answers().get("1").notAttempted());
    }

    @Test
    void contdWithoutNumberJoinsThePreviousBlock() {
        Rubric rubric = rubric("1", "2");
        List<PageTranscript> pages = List.of(
                page(1, block("q2", 1, 700, "Q2")),
                page(2, block("more", 2, 50, "contd.", "", LabelSource.UNASSIGNED, true)));

        BlockGrouper.Grouping g = grouper.group(pages, rubric, Map.of());

        assertEquals(List.of("q2", "more"), blockIds(g.answers().get("2").attempts().get(0)));
    }

    @Test
    void teacherReassignmentWins() {
        Rubric rubric = rubric("3", "8");
        List<PageTranscript> pages = List.of(page(1, block("x", 1, 100, "Q8")));

        BlockGrouper.Grouping g = grouper.group(pages, rubric, Map.of("x", "3"));

        assertFalse(g.answers().get("3").notAttempted());
        assertTrue(g.answers().get("8").notAttempted());
    }

    @Test
    void teacherCanUnassignABlock() {
        Rubric rubric = rubric("1");
        List<PageTranscript> pages = List.of(page(1, block("x", 1, 100, "Q1")));

        BlockGrouper.Grouping g = grouper.group(pages, rubric, Map.of("x", BlockGrouper.UNASSIGNED));

        assertTrue(g.answers().get("1").notAttempted());
        assertEquals(1, g.unassigned().size());
    }

    @Test
    void labelForAQuestionNotOnThePaperFallsBackToTheGuess() {
        Rubric rubric = rubric("1", "2", "3");
        // Student wrote "8" (or the AI read 3 as 8); the AI's guess from the content is 3.
        List<PageTranscript> pages = List.of(page(1, block("x", 1, 100, "8", "3", LabelSource.GUESSED, false)));

        BlockGrouper.Grouping g = grouper.group(pages, rubric, Map.of());

        assertFalse(g.answers().get("3").notAttempted());
        assertTrue(g.flagsFor("3").contains(Flag.GUESSED_LABEL));
    }
}
