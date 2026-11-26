package com.evaluator.grading;

import com.evaluator.model.DuplicateRule;
import com.evaluator.model.PointResult;
import com.evaluator.model.PointStatus;
import com.evaluator.model.Question;
import com.evaluator.model.QuestionType;
import com.evaluator.model.RubricPoint;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Total recomputation, clamping, duplicate rule and rubric validation. */
class ScoringAndValidationTest {

    @Test
    void pointMarksAreRoundedToHalvesAndClamped() {
        assertEquals(1.5, ScoreCalculator.clampPoint(1.3, 2));
        assertEquals(1.0, ScoreCalculator.clampPoint(1.2, 2));
        assertEquals(2.0, ScoreCalculator.clampPoint(7, 2), "never more than the point's max");
        assertEquals(0.0, ScoreCalculator.clampPoint(-1, 2), "never negative");
        assertEquals(0.0, ScoreCalculator.clampPoint(Double.NaN, 2), "broken values count as 0");
        assertEquals(1.5, ScoreCalculator.clampPoint(1.5, 1.5));
    }

    @Test
    void totalIsRecomputedFromThePointsNotTakenFromTheAi() {
        List<PointResult> points = List.of(
                point(0, 1, 1), point(1, 0.5, 1.5), point(2, 1.5, 1.5), point(3, 1, 1));

        assertEquals(4.0, ScoreCalculator.total(points));
    }

    @Test
    void duplicateRuleKeepsBestOrLast() {
        List<Double> attempts = List.of(2.0, 4.5, 3.0);

        assertEquals(1, ScoreCalculator.chooseAttempt(attempts, DuplicateRule.KEEP_BEST));
        assertEquals(2, ScoreCalculator.chooseAttempt(attempts, DuplicateRule.KEEP_LAST));
        assertEquals(0, ScoreCalculator.chooseAttempt(List.of(3.0, 3.0), DuplicateRule.KEEP_BEST), "tie keeps the first");
    }

    @Test
    void validRubricPasses() {
        RubricValidator.Result r = RubricValidator.validate(List.of(
                question("1", 5, 1, 1.5, 1.5, 1),
                question("2", 5, 1, 1, 2, 1)), 10);

        assertTrue(r.ok(), r.errors().toString());
        assertTrue(r.warnings().isEmpty());
    }

    @Test
    void pointsMustAddUpToMaxMarks() {
        RubricValidator.Result r = RubricValidator.validate(List.of(question("1", 5, 1, 1.5, 1.5)), 5);

        assertFalse(r.ok());
        assertTrue(r.errors().get(0).contains("add up to 4"), r.errors().toString());
    }

    @Test
    void marksMustBePositiveHalfSteps() {
        RubricValidator.Result r = RubricValidator.validate(List.of(question("1", 2, 0.75, 1.25)), 2);

        assertEquals(2, r.errors().size(), r.errors().toString());
        assertTrue(r.errors().get(0).contains("steps of 0.5"));
    }

    @Test
    void duplicateAndEmptyQuestionsAreErrors() {
        RubricValidator.Result r = RubricValidator.validate(List.of(
                question("1", 2, 2), question("1", 2, 2),
                new Question("2", "", "", 3, QuestionType.THEORY, List.of(), null)), 7);

        assertTrue(r.errors().stream().anyMatch(e -> e.contains("more than once")));
        assertTrue(r.errors().stream().anyMatch(e -> e.contains("at least one")));
    }

    @Test
    void examTotalMismatchIsOnlyAWarning() {
        // "Answer any four of five" papers add up to more than the total.
        RubricValidator.Result r = RubricValidator.validate(List.of(question("1", 5, 5), question("2", 5, 5)), 5);

        assertTrue(r.ok());
        assertEquals(1, r.warnings().size());
    }

    private static PointResult point(int i, double marks, double max) {
        return new PointResult(i, "p" + i, PointStatus.PARTIAL, marks, max, "e", List.of(), true);
    }

    private static Question question(String number, double max, double... points) {
        List<RubricPoint> list = new java.util.ArrayList<>();
        for (double p : points) {
            list.add(new RubricPoint("point", p));
        }
        return new Question(number, "", "text", max, QuestionType.THEORY, list, null);
    }
}
