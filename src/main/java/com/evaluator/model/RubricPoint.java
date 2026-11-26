package com.evaluator.model;

/**
 * One marking point of a question, e.g. "Definition of polymorphism" (1 mark),
 * or for a numerical "Correct formula" (1 mark).
 */
public record RubricPoint(String text, double marks) {
}
