package com.evaluator.model;

import java.util.List;

/** All results for one answer sheet: used by the review screen, the PDF and the Excel export. */
public record SheetResult(long sheetId, List<QuestionResult> questions, double total, double maxTotal,
                          List<String> strengths, List<String> improvements, boolean suspicious,
                          boolean teacherChangedMarks) {

    public SheetResult {
        questions = questions == null ? List.of() : List.copyOf(questions);
        strengths = strengths == null ? List.of() : List.copyOf(strengths);
        improvements = improvements == null ? List.of() : List.copyOf(improvements);
    }
}
