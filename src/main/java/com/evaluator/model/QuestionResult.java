package com.evaluator.model;

import com.fasterxml.jackson.annotation.JsonIgnore;

import java.util.List;
import java.util.Set;

/**
 * Final result for one rubric question on one sheet.
 *
 * @param questionLabel  "1", "3a", ...
 * @param awarded        total marks, always recomputed in Java from the points
 * @param confidence     AI confidence 0..1 (below the threshold = flagged)
 * @param feedback       one or two sentences of overall feedback
 * @param pages          pages where the answer was found (for the summary table)
 * @param teacherEdited  true once the teacher changed anything in this question
 */
public record QuestionResult(String questionLabel, QuestionStatus status, List<PointResult> points,
                             List<AnswerError> errors, double awarded, double maxMarks,
                             double confidence, String feedback, boolean alternativeAnswer,
                             Set<Flag> flags, List<Integer> pages, boolean teacherEdited) {

    public QuestionResult {
        points = points == null ? List.of() : List.copyOf(points);
        errors = errors == null ? List.of() : List.copyOf(errors);
        flags = flags == null ? Set.of() : Set.copyOf(flags);
        pages = pages == null ? List.of() : List.copyOf(pages);
        feedback = feedback == null ? "" : feedback;
    }

    /** Result for a question with no answer block anywhere on the sheet. */
    public static QuestionResult notAttempted(String label, double maxMarks) {
        return new QuestionResult(label, QuestionStatus.NOT_ATTEMPTED, List.of(), List.of(), 0,
                maxMarks, 1.0, "Not attempted", false, Set.of(), List.of(), false);
    }

    @JsonIgnore
    public boolean fullMarks() {
        return awarded >= maxMarks;
    }
}
