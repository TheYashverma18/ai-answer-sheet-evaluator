package com.evaluator.model;

import java.util.List;

/**
 * A numbered error marker drawn on the output PDF.
 *
 * @param number     1, 2, 3 ... matching the entry in the feedback column
 * @param comment    short comment, at most 12 words
 * @param deduction  marks lost because of this error
 * @param itemIds    items to highlight (WRONG); for MISSING the caret goes at the end of the answer
 */
public record AnswerError(int number, ErrorKind kind, String comment, double deduction,
                          List<String> itemIds) {

    public AnswerError {
        itemIds = itemIds == null ? List.of() : List.copyOf(itemIds);
    }
}
