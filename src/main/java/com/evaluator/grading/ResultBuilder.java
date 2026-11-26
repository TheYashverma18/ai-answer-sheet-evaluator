package com.evaluator.grading;

import com.evaluator.ai.dto.GradingResponse;
import com.evaluator.model.AnswerAttempt;
import com.evaluator.model.AnswerError;
import com.evaluator.model.ContentItem;
import com.evaluator.model.ErrorKind;
import com.evaluator.model.Flag;
import com.evaluator.model.PointResult;
import com.evaluator.model.PointStatus;
import com.evaluator.model.Question;
import com.evaluator.model.QuestionResult;
import com.evaluator.model.QuestionStatus;
import com.evaluator.model.RubricPoint;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Turns the AI's grade for one question into a {@link QuestionResult}, double-checking
 * everything: every rubric point is present, marks are clamped and rounded, evidence is
 * verified, unknown item ids are dropped, and the total is recomputed in Java.
 */
public class ResultBuilder {

    private static final int MAX_COMMENT_WORDS = 12;

    private final EvidenceVerifier verifier;
    private final double confidenceThreshold;

    public ResultBuilder(EvidenceVerifier verifier, double confidenceThreshold) {
        this.verifier = verifier;
        this.confidenceThreshold = confidenceThreshold;
    }

    /**
     * @param extraFlags flags decided outside the AI's answer (guessed label, bad scan, answered twice)
     */
    public QuestionResult build(Question q, GradingResponse.QuestionGrade grade, AnswerAttempt attempt,
                                Set<Flag> extraFlags) {
        Map<String, ContentItem> items = itemsOf(attempt);

        // 1. One PointResult per rubric point, in rubric order. A point the AI skipped = 0.
        List<PointResult> points = new ArrayList<>();
        for (int i = 0; i < q.points().size(); i++) {
            RubricPoint rp = q.points().get(i);
            GradingResponse.PointGrade pg = findPoint(grade, i);
            if (pg == null) {
                points.add(new PointResult(i, rp.text(), PointStatus.MISSING, 0, rp.marks(), "", List.of(), true));
                continue;
            }
            double marks = ScoreCalculator.clampPoint(pg.marksAwarded(), rp.marks());
            PointStatus status = marks <= 0 ? PointStatus.MISSING : (marks >= rp.marks() ? PointStatus.FULL : PointStatus.PARTIAL);
            points.add(new PointResult(i, rp.text(), status, marks, rp.marks(), pg.evidence(),
                    knownIds(pg.itemIds(), items), true));
        }

        // 2. Evidence must really be in the student's answer.
        EvidenceVerifier.Result verified = verifier.verify(points, items);
        points = verified.points();

        // 3. Errors: keep only real item ids, short comments, non-negative deductions, renumbered.
        List<AnswerError> errors = new ArrayList<>();
        List<GradingResponse.ErrorEntry> aiErrors = grade.errors() == null ? List.of() : grade.errors();
        for (GradingResponse.ErrorEntry e : aiErrors) {
            ErrorKind kind = e.kind() == null ? ErrorKind.WRONG : e.kind();
            errors.add(new AnswerError(errors.size() + 1, kind, shorten(e.comment()),
                    Math.max(0, ScoreCalculator.roundToHalf(e.marksDeducted())), knownIds(e.itemIds(), items)));
        }

        // 4. Flags.
        Set<Flag> flags = EnumSet.noneOf(Flag.class);
        flags.addAll(extraFlags);
        double confidence = Math.max(0, Math.min(1, grade.confidence()));
        if (confidence < confidenceThreshold) {
            flags.add(Flag.LOW_CONFIDENCE);
        }
        if (grade.alternativeAnswer()) {
            flags.add(Flag.ALTERNATIVE_ANSWER);
        }
        if (verified.anyNotFound()) {
            flags.add(Flag.EVIDENCE_NOT_FOUND);
        }

        return new QuestionResult(q.label(), QuestionStatus.GRADED, points, errors, ScoreCalculator.total(points),
                q.maxMarks(), confidence, grade.feedback(), grade.alternativeAnswer(), flags, attempt.pages(), false);
    }

    /** Result when the AI failed twice for this question: 0 marks, teacher must check. */
    public static QuestionResult needsManualCheck(Question q, AnswerAttempt attempt, String reason) {
        List<Integer> pages = attempt == null ? List.of() : attempt.pages();
        return new QuestionResult(q.label(), QuestionStatus.NEEDS_MANUAL_CHECK, List.of(), List.of(), 0,
                q.maxMarks(), 0, "Needs manual check: " + reason, false, EnumSet.of(Flag.AI_FAILURE), pages, false);
    }

    /** Every content item of an attempt, by id. */
    public static Map<String, ContentItem> itemsOf(AnswerAttempt attempt) {
        Map<String, ContentItem> items = new LinkedHashMap<>();
        attempt.blocks().forEach(b -> b.items().forEach(i -> items.put(i.id(), i)));
        return items;
    }

    private static GradingResponse.PointGrade findPoint(GradingResponse.QuestionGrade grade, int index) {
        if (grade.points() == null) {
            return null;
        }
        return grade.points().stream().filter(p -> p.pointIndex() == index).findFirst().orElse(null);
    }

    private static List<String> knownIds(List<String> ids, Map<String, ContentItem> items) {
        return ids == null ? List.of() : ids.stream().filter(items::containsKey).distinct().toList();
    }

    /** At most 12 words, as the spec asks for marker comments. */
    static String shorten(String comment) {
        if (comment == null) {
            return "";
        }
        String[] words = comment.trim().split("\\s+");
        if (words.length <= MAX_COMMENT_WORDS) {
            return comment.trim();
        }
        return String.join(" ", Arrays.copyOf(words, MAX_COMMENT_WORDS)) + "...";
    }
}
