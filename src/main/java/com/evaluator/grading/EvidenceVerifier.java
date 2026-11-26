package com.evaluator.grading;

import com.evaluator.model.ContentItem;
import com.evaluator.model.ContentType;
import com.evaluator.model.PointResult;
import com.evaluator.util.FuzzyMatcher;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Checks that every mark the AI gave is backed by something the student actually wrote.
 *
 * <ul>
 *   <li>Text evidence (TEXT, MATH, CODE, TABLE): the quote must match the transcript with
 *       similarity ≥ the threshold (0.8), first in the items the AI cited, then anywhere in
 *       the answer.</li>
 *   <li>Diagram evidence is a description, not a quote, so it is checked differently: the AI
 *       must cite at least one DIAGRAM item that really exists in this answer.</li>
 * </ul>
 * If the evidence can't be found, the point gets 0 marks and is flagged "evidence not found".
 * Points the AI gave 0 marks need no evidence.
 */
public class EvidenceVerifier {

    /** The checked points and whether any of them failed. */
    public record Result(List<PointResult> points, boolean anyNotFound) {
    }

    private final double threshold;

    public EvidenceVerifier(double threshold) {
        this.threshold = threshold;
    }

    /**
     * @param points       the AI's points for one question (marks already clamped)
     * @param answerItems  every content item of the graded attempt, by id
     */
    public Result verify(List<PointResult> points, Map<String, ContentItem> answerItems) {
        List<PointResult> checked = new ArrayList<>();
        boolean anyNotFound = false;
        for (PointResult p : points) {
            if (p.marksAwarded() <= 0 || isBacked(p, answerItems)) {
                checked.add(p);
            } else {
                anyNotFound = true;
                checked.add(new PointResult(p.pointIndex(), p.pointText(), p.status(), 0, p.maxMarks(),
                        p.evidence(), p.itemIds(), false));
            }
        }
        return new Result(checked, anyNotFound);
    }

    boolean isBacked(PointResult p, Map<String, ContentItem> answerItems) {
        List<ContentItem> cited = p.itemIds().stream()
                .map(answerItems::get)
                .filter(java.util.Objects::nonNull)
                .toList();

        // Diagram evidence: a real DIAGRAM item must be cited.
        if (cited.stream().anyMatch(i -> i.type() == ContentType.DIAGRAM)) {
            return true;
        }
        if (p.evidence().isBlank()) {
            return false;
        }
        // Text evidence: look in the cited items first, then in the whole answer.
        if (!cited.isEmpty() && FuzzyMatcher.bestSubstringSimilarity(p.evidence(), joinText(cited)) >= threshold) {
            return true;
        }
        return FuzzyMatcher.bestSubstringSimilarity(p.evidence(), joinText(answerItems.values())) >= threshold;
    }

    private static String joinText(java.util.Collection<ContentItem> items) {
        return items.stream().map(ContentItem::text).collect(Collectors.joining(" \n "));
    }
}
