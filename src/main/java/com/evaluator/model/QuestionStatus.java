package com.evaluator.model;

/** Result state of one question on one sheet. */
public enum QuestionStatus {
    GRADED,
    NOT_ATTEMPTED,      // no answer block was found: 0 marks
    NEEDS_MANUAL_CHECK  // AI failed twice, or the scan was unreadable
}
