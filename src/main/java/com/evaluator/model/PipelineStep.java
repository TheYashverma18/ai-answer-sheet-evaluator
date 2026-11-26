package com.evaluator.model;

/**
 * The last pipeline step that finished and was saved for a sheet.
 * After a crash the job restarts from the step after this one, so finished work is never repeated.
 */
public enum PipelineStep {
    NONE,
    TRANSCRIBED,  // Step A saved for every page
    GRADED        // Step B saved, totals recomputed
}
