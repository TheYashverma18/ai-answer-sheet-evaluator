package com.evaluator.ai.dto;

import com.evaluator.model.QuestionType;

import java.util.List;

/**
 * Exactly the JSON shape Gemini returns for rubric generation.
 * The JSON schema sent to Gemini is generated from these records, so the AI can't
 * return anything else. Mapped to {@code model.Question} by the rubric service.
 */
public record RubricResponse(List<RubricQuestion> questions) {

    /**
     * @param number               main number, e.g. "3"
     * @param subPart              "a", "b" ... or "" if none
     * @param referenceDiagramPage 1-based page of the answer key that holds a reference diagram, or 0
     * @param referenceDiagramBox  [y_min, x_min, y_max, x_max] 0..1000 on that page, or empty
     */
    public record RubricQuestion(String number, String subPart, String text, double maxMarks,
                                 QuestionType type, List<Point> points,
                                 int referenceDiagramPage, List<Integer> referenceDiagramBox) {
    }

    public record Point(String text, double marks) {
    }
}
