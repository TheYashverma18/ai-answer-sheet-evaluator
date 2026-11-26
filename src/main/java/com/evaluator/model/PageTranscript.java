package com.evaluator.model;

import java.util.List;

/**
 * Step A output for one page.
 *
 * @param rotation     degrees clockwise needed to make the page upright (0, 90, 180, 270)
 * @param legibility   0..1; below the threshold the page is flagged "Bad scan"
 * @param answerSheet  false if the page is clearly not an answer sheet (e.g. a question paper)
 * @param studentName  name written on the sheet (page 1 only), or null
 * @param usn          USN written on the sheet (page 1 only), or null
 */
public record PageTranscript(int page, int rotation, double legibility, boolean answerSheet,
                             String studentName, String usn, List<AnswerBlock> blocks) {

    public PageTranscript {
        blocks = blocks == null ? List.of() : List.copyOf(blocks);
    }
}
