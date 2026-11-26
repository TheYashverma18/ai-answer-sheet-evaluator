package com.evaluator.model;

import java.util.List;
import java.util.Optional;

/** All questions of an exam. Every sheet is graded against the approved version. */
public record Rubric(long examId, int version, boolean approved, List<Question> questions) {

    public Rubric {
        questions = questions == null ? List.of() : List.copyOf(questions);
    }

    public Optional<Question> find(String label) {
        return questions.stream().filter(q -> q.label().equalsIgnoreCase(label)).findFirst();
    }

    public double totalMarks() {
        return questions.stream().mapToDouble(Question::maxMarks).sum();
    }
}
