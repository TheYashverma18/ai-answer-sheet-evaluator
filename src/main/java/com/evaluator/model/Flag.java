package com.evaluator.model;

/** Something the teacher should look at. Shown highlighted in the review screens. */
public enum Flag {
    LOW_CONFIDENCE("Low confidence"),
    EVIDENCE_NOT_FOUND("Evidence not found"),
    ALTERNATIVE_ANSWER("Alternative answer"),
    SUSPICIOUS("Suspicious content"),
    BAD_SCAN("Bad scan: rescan recommended"),
    GUESSED_LABEL("Guessed question label"),
    UNASSIGNED_BLOCK("Unassigned answer block"),
    ANSWERED_TWICE("Answered twice"),
    AI_FAILURE("AI failure: needs manual check"),
    DUPLICATE_USN("Duplicate USN"),
    NAME_FROM_SHEET("Name read from sheet: please confirm"),
    NAME_MISSING("Student name missing");

    private final String label;

    Flag(String label) {
        this.label = label;
    }

    /** Human-readable text for the UI. */
    public String label() {
        return label;
    }
}
