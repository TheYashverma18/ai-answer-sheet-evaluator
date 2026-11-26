package com.evaluator.ai.dto;

import com.evaluator.model.ContentType;
import com.evaluator.model.LabelSource;

import java.util.List;

/**
 * Exactly the JSON shape Gemini returns for Step A (transcribe and locate).
 * Per-page mode returns one page; whole-sheet mode returns every page in one response.
 */
public record TranscriptionResponse(List<Page> pages) {

    /**
     * @param rotation      clockwise degrees needed to make the page upright: 0, 90, 180 or 270
     * @param legibility    0..1
     * @param answerSheet   false if this is clearly not a student's answer sheet
     * @param studentName   only on page 1, if written; otherwise ""
     * @param usn           only on page 1, if written; otherwise ""
     */
    public record Page(int page, int rotation, double legibility, boolean answerSheet,
                       String studentName, String usn, List<Block> blocks) {
    }

    /**
     * @param writtenLabel    the label exactly as written, or "" if none
     * @param guessedQuestion best guess like "3a" when the label is missing/unclear, else ""
     */
    public record Block(String writtenLabel, String guessedQuestion, LabelSource labelSource,
                        double labelConfidence, boolean continuation, List<Item> items) {
    }

    /**
     * @param id        e.g. "p2-q3-i4"
     * @param box2d     [y_min, x_min, y_max, x_max], normalised 0..1000, origin top-left
     * @param text      TEXT lines, MATH as LaTeX, CODE with indentation; "" for DIAGRAM/TABLE
     * @param language  programming language for CODE, else ""
     */
    public record Item(String id, ContentType type, List<Integer> box2d, String text, String language,
                       Diagram diagram, List<List<String>> tableRows) {
    }

    public record Diagram(String shapeType, List<String> nodes, List<String> edges, List<String> labels) {
    }
}
