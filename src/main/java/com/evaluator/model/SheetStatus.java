package com.evaluator.model;

/** Status of one answer sheet in the batch queue and the review inbox. */
public enum SheetStatus {
    QUEUED,
    TRANSCRIBING,      // Step A running
    GRADING,           // Step B running
    READY_FOR_REVIEW,
    APPROVED,
    FAILED,            // with a reason and an attempt count; can be retried
    BAD_SCAN,          // every page failed the quality check
    WRONG_FILE,        // not an answer sheet (e.g. the question paper)
    CANCELLED;

    /** True while a worker is busy with this sheet. Reset to QUEUED on startup after a crash. */
    public boolean inProgress() {
        return this == TRANSCRIBING || this == GRADING;
    }
}
