package com.evaluator.ui;

import com.evaluator.model.Flag;
import com.evaluator.review.ReviewService.InboxStatus;
import javafx.scene.control.Label;

/** Small coloured labels for statuses and flags. */
final class Chips {

    private Chips() {
    }

    static Label status(InboxStatus status) {
        String style = switch (status) {
            case NEEDS_ATTENTION -> "chip-attention";
            case READY -> "chip-ready";
            case APPROVED -> "chip-approved";
            case FAILED -> "chip-failed";
            case PROCESSING -> "chip-processing";
        };
        return chip(status.label(), style);
    }

    /** Red for flags that usually mean the marks are wrong; amber for "please have a look". */
    static Label flag(Flag flag) {
        boolean serious = switch (flag) {
            case EVIDENCE_NOT_FOUND, SUSPICIOUS, AI_FAILURE, BAD_SCAN, UNASSIGNED_BLOCK -> true;
            default -> false;
        };
        return chip(flag.label(), serious ? "chip-flag-red" : "chip-flag");
    }

    static Label chip(String text, String style) {
        Label l = new Label(text);
        l.getStyleClass().addAll("chip", style);
        return l;
    }
}
