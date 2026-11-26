package com.evaluator.grading;

import java.util.List;

/**
 * Sheet-level feedback from Step B, stored as JSON in sheet_job.summary_json and shown on the
 * PDF's summary page.
 */
public record SheetSummary(List<String> strengths, List<String> improvements, boolean suspicious,
                           String suspiciousReason) {

    public SheetSummary {
        strengths = strengths == null ? List.of() : List.copyOf(strengths);
        improvements = improvements == null ? List.of() : List.copyOf(improvements);
        suspiciousReason = suspiciousReason == null ? "" : suspiciousReason;
    }

    public static SheetSummary empty() {
        return new SheetSummary(List.of(), List.of(), false, "");
    }
}
