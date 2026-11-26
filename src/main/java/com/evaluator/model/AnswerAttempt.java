package com.evaluator.model;

import java.util.List;

/**
 * One attempt at a question: one or more blocks in page order
 * (several blocks when the answer continues on another page).
 */
public record AnswerAttempt(int attemptNo, List<AnswerBlock> blocks) {

    public AnswerAttempt {
        blocks = blocks == null ? List.of() : List.copyOf(blocks);
    }

    /** Pages this attempt appears on, in order, without duplicates. */
    public List<Integer> pages() {
        return blocks.stream().map(AnswerBlock::page).distinct().sorted().toList();
    }
}
