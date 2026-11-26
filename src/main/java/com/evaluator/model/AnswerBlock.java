package com.evaluator.model;

import com.fasterxml.jackson.annotation.JsonIgnore;

import java.util.List;

/**
 * A run of answer content on ONE page that belongs to one question.
 * Answers can be out of order and spread over pages, so blocks are grouped by
 * question number in Java ({@code grading.BlockGrouper}), never by page order.
 *
 * @param id               e.g. "p2-b1"
 * @param page             1-based page number
 * @param writtenLabel     the label exactly as the student wrote it ("Q3", "3)", "Ans 3(a)",
 *                         "Q3 contd."), or "" if none
 * @param guessedQuestion  the AI's best guess (e.g. "3a") when the label is missing or unclear
 * @param labelSource      WRITTEN, GUESSED or UNASSIGNED
 * @param labelConfidence  0..1, how sure the AI is about the question number
 * @param continuation     true if the student marked it as a continuation ("contd.")
 */
public record AnswerBlock(String id, int page, String writtenLabel, String guessedQuestion,
                          LabelSource labelSource, double labelConfidence, boolean continuation,
                          List<ContentItem> items) {

    public AnswerBlock {
        writtenLabel = writtenLabel == null ? "" : writtenLabel;
        guessedQuestion = guessedQuestion == null ? "" : guessedQuestion;
        items = items == null ? List.of() : List.copyOf(items);
    }

    /** Box around all items that have a valid box, or null if none has one. */
    @JsonIgnore
    public Box boundingBox() {
        Box result = null;
        for (ContentItem item : items) {
            if (item.box() != null && item.box().isValid()) {
                result = (result == null) ? item.box() : result.union(item.box());
            }
        }
        return result;
    }

    /** All transcribed text of this block, item by item, with item IDs (sent to Step B). */
    @JsonIgnore
    public String transcriptWithIds() {
        StringBuilder sb = new StringBuilder();
        for (ContentItem item : items) {
            sb.append('[').append(item.id()).append("] (").append(item.type()).append(") ")
              .append(item.text()).append('\n');
        }
        return sb.toString();
    }
}
