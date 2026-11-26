package com.evaluator.ai.dto;

import com.evaluator.model.ErrorKind;
import com.evaluator.model.PointStatus;

import java.util.List;

/**
 * Exactly the JSON shape Gemini returns for Step B (grading).
 * Java never trusts these numbers: totals are recomputed, marks clamped and evidence verified.
 */
public record GradingResponse(List<QuestionGrade> questions, List<String> strengths,
                              List<String> improvements, boolean suspicious, String suspiciousReason) {

    /**
     * @param question          rubric label, e.g. "1" or "3a"
     * @param confidence        0..1
     * @param feedback          one or two sentences
     * @param alternativeAnswer true if the student used a valid approach that isn't in the key
     */
    public record QuestionGrade(String question, List<PointGrade> points, List<ErrorEntry> errors,
                                double confidence, String feedback, boolean alternativeAnswer) {
    }

    /**
     * @param pointIndex 0-based index into the rubric points of this question
     * @param evidence   exact quote from the transcript, or a description for diagrams
     * @param itemIds    content item IDs the evidence came from
     */
    public record PointGrade(int pointIndex, PointStatus status, double marksAwarded, String evidence,
                             List<String> itemIds) {
    }

    /**
     * @param comment       at most 12 words
     * @param marksDeducted marks lost for this error
     */
    public record ErrorEntry(ErrorKind kind, String comment, double marksDeducted, List<String> itemIds) {
    }
}
