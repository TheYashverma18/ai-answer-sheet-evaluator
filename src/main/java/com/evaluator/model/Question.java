package com.evaluator.model;

import com.fasterxml.jackson.annotation.JsonIgnore;

import java.util.List;

/**
 * One question of the rubric.
 *
 * @param number                main question number, e.g. "3"
 * @param subPart               sub-part letter, e.g. "a", or "" if none
 * @param text                  question text as read from the question paper
 * @param maxMarks              marks for this question (or sub-part)
 * @param type                  decides which grading rules apply
 * @param points                marking points; their marks must add up to maxMarks
 * @param referenceDiagramPath  PNG crop of the diagram in the answer key, or null
 */
public record Question(String number, String subPart, String text, double maxMarks,
                       QuestionType type, List<RubricPoint> points, String referenceDiagramPath) {

    public Question {
        subPart = subPart == null ? "" : subPart.trim().toLowerCase();
        points = points == null ? List.of() : List.copyOf(points);
    }

    /** Label used everywhere in the UI and results: "3", "3a", "3b". */
    @JsonIgnore
    public String label() {
        return number + subPart;
    }

    /** Sum of the rubric point marks (should equal maxMarks). */
    @JsonIgnore
    public double pointsTotal() {
        return points.stream().mapToDouble(RubricPoint::marks).sum();
    }
}
