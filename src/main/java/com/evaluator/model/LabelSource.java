package com.evaluator.model;

/** Where an answer block's question number came from. */
public enum LabelSource {
    WRITTEN,    // the student wrote the label ("Q3", "3)", "Ans 3", ...)
    GUESSED,    // no/unclear label; the AI matched the content to the question paper
    UNASSIGNED  // the AI couldn't decide; the teacher must assign it
}
