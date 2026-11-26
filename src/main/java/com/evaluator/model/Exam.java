package com.evaluator.model;

import java.time.Instant;

/**
 * An exam set up by the teacher.
 *
 * @param instructions   optional teacher instructions added to every grading call,
 *                       e.g. "Java only" or "deduct 1 mark if time complexity is missing"
 * @param rubricVersion  goes up by one every time the rubric is approved
 */
public record Exam(long id, String name, String subject, double totalMarks, String instructions,
                   String questionPaperPath, String answerKeyPath, DuplicateRule duplicateRule,
                   int rubricVersion, boolean rubricApproved, Instant createdAt) {

    /** A new, not-yet-saved exam (id 0). */
    public static Exam create(String name, String subject, double totalMarks, String instructions) {
        return new Exam(0, name, subject, totalMarks, instructions == null ? "" : instructions,
                null, null, DuplicateRule.KEEP_BEST, 0, false, Instant.now());
    }

    public Exam withId(long newId) {
        return new Exam(newId, name, subject, totalMarks, instructions, questionPaperPath,
                answerKeyPath, duplicateRule, rubricVersion, rubricApproved, createdAt);
    }

    public Exam withFiles(String paperPath, String keyPath) {
        return new Exam(id, name, subject, totalMarks, instructions, paperPath, keyPath,
                duplicateRule, rubricVersion, rubricApproved, createdAt);
    }
}
