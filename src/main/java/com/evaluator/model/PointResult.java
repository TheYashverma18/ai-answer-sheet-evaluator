package com.evaluator.model;

import java.util.List;

/**
 * The grade for one rubric point.
 *
 * @param pointIndex        index into {@link Question#points()}
 * @param evidence          quote (or diagram description) from the student's answer
 * @param itemIds           content items the evidence came from
 * @param evidenceVerified  false if Java could not find the evidence in the transcript
 *                          (the point is then set to 0 and flagged)
 */
public record PointResult(int pointIndex, String pointText, PointStatus status, double marksAwarded,
                          double maxMarks, String evidence, List<String> itemIds,
                          boolean evidenceVerified) {

    public PointResult {
        itemIds = itemIds == null ? List.of() : List.copyOf(itemIds);
        evidence = evidence == null ? "" : evidence;
    }

    public PointResult withMarks(double marks) {
        return new PointResult(pointIndex, pointText, status, marks, maxMarks, evidence, itemIds,
                evidenceVerified);
    }
}
