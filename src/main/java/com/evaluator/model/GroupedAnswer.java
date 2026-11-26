package com.evaluator.model;

import java.util.List;

/**
 * Everything a student wrote for one rubric question ("1", "3a"), collected from all pages.
 * Usually one attempt; two or more means the question was answered twice.
 */
public record GroupedAnswer(String questionLabel, List<AnswerAttempt> attempts) {

    public GroupedAnswer {
        attempts = attempts == null ? List.of() : List.copyOf(attempts);
    }

    public boolean notAttempted() {
        return attempts.isEmpty();
    }

    public boolean answeredTwice() {
        return attempts.size() > 1;
    }
}
