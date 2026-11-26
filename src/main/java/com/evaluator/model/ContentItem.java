package com.evaluator.model;

import java.util.List;

/**
 * One piece of an answer: a paragraph, a maths step, a code fragment, a diagram or a table.
 *
 * @param id         stable ID such as "p2-q3-i4" (page 2, block for Q3, item 4); grading
 *                   results point back to items with this ID
 * @param box        where it is on the page (may be null or invalid; drawing is then skipped)
 * @param text       transcribed lines (TEXT), LaTeX (MATH) or code with indentation (CODE)
 * @param language   programming language for CODE items, if recognisable
 * @param diagram    structured description for DIAGRAM items
 * @param tableRows  rows of cells for TABLE items
 */
public record ContentItem(String id, ContentType type, Box box, String text, String language,
                          DiagramInfo diagram, List<List<String>> tableRows) {

    public ContentItem {
        text = text == null ? "" : text;
        tableRows = tableRows == null ? List.of() : tableRows.stream().map(List::copyOf).toList();
    }

    /** Same item with corrected text (the teacher fixed a misread transcript). */
    public ContentItem withText(String newText) {
        return new ContentItem(id, type, box, newText, language, diagram, tableRows);
    }
}
