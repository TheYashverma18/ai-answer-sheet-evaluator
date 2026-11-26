package com.evaluator.grading;

import com.evaluator.model.DuplicateRule;
import com.evaluator.model.PointResult;

import java.util.List;

/**
 * All mark arithmetic happens here, in Java. The AI's own totals are never used.
 */
public final class ScoreCalculator {

    private ScoreCalculator() {
    }

    /** Rounds to the nearest half mark: 1.2 → 1.0, 1.3 → 1.5, 0.75 → 1.0. */
    public static double roundToHalf(double marks) {
        return Math.round(marks * 2) / 2.0;
    }

    /**
     * Marks for one rubric point: rounded to a half mark, then kept between 0 and the
     * point's maximum. NaN (a broken AI value) counts as 0.
     */
    public static double clampPoint(double awarded, double max) {
        if (Double.isNaN(awarded)) {
            return 0;
        }
        return Math.max(0, Math.min(max, roundToHalf(awarded)));
    }

    /** Question total = sum of its points (each already clamped). */
    public static double total(List<PointResult> points) {
        return points.stream().mapToDouble(PointResult::marksAwarded).sum();
    }

    /**
     * Which attempt counts when a question was answered twice.
     *
     * @param attemptTotals totals in the order the attempts appear on the sheet
     * @return index of the attempt to keep
     */
    public static int chooseAttempt(List<Double> attemptTotals, DuplicateRule rule) {
        if (attemptTotals.isEmpty()) {
            throw new IllegalArgumentException("no attempts");
        }
        if (rule == DuplicateRule.KEEP_LAST) {
            return attemptTotals.size() - 1;
        }
        int best = 0;
        for (int i = 1; i < attemptTotals.size(); i++) {
            if (attemptTotals.get(i) > attemptTotals.get(best)) {
                best = i;   // strictly greater: on a tie the first attempt is kept
            }
        }
        return best;
    }
}
