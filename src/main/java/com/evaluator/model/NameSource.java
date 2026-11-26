package com.evaluator.model;

/** Where a sheet's student name / USN came from. */
public enum NameSource {
    FILE_NAME,  // parsed from USN_Name.pdf
    SHEET,      // read from page 1 by the AI: must be confirmed by the teacher
    TEACHER,    // typed in by the teacher
    UNKNOWN
}
