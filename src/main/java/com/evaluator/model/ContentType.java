package com.evaluator.model;

/** What a transcribed content item contains. */
public enum ContentType {
    TEXT,     // transcribed lines
    MATH,     // transcribed as LaTeX
    CODE,     // indentation preserved, plus language if recognisable
    DIAGRAM,  // structured description: nodes, edges, labels, shape type
    TABLE     // rows and columns
}
