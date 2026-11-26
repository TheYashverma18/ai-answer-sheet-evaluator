package com.evaluator.model;

import java.time.Instant;

/**
 * A teacher's change to an AI mark. Feeds the "AI vs teacher agreement" analytics.
 * pointIndex is -1 when the whole question total was changed.
 */
public record TeacherOverride(long sheetId, String questionLabel, int pointIndex, QuestionType type,
                              double aiMarks, double teacherMarks, Instant changedAt) {
}
