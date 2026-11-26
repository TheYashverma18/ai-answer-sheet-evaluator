package com.evaluator.model;

/** Kind of question. Decides what rubric points look like and which grading rules apply. */
public enum QuestionType {
    THEORY,     // concepts and facts
    NUMERICAL,  // step marking: formula, substitution, working, answer + unit
    CODE,       // code / pseudocode / DSA: logic, edge cases, output, complexity
    DIAGRAM,    // structure, connections and labels
    MIXED       // a combination; each part uses its own rules
}
