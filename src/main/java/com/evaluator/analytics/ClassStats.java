package com.evaluator.analytics;

import com.evaluator.model.QuestionType;

import java.util.List;

/**
 * Everything the analytics dashboard shows for one exam.
 *
 * @param sheetsChecked  graded sheets (ready for review or approved)
 */
public record ClassStats(int sheetsChecked, int sheetsApproved, double maxTotal, double average, double highest,
                         double lowest, List<QuestionAverage> questionAverages, List<Bin> distribution,
                         List<QuestionAverage> weakestQuestions, List<WeakTopic> weakTopics, Agreement agreement) {

    public record QuestionAverage(String label, double average, double maxMarks) {
        public double percent() {
            return maxMarks <= 0 ? 0 : 100 * average / maxMarks;
        }
    }

    /** One bar of the marks distribution. */
    public record Bin(String range, int students) {
    }

    /** A rubric point many students missed. */
    public record WeakTopic(String questionLabel, String point, int missedBy, int outOf) {
    }

    /**
     * How often the teacher kept the AI's marks, on reviewed sheets.
     *
     * @param questions         reviewed question results counted
     * @param agreementPercent  % where the final marks equal the AI's marks
     * @param averageChange     average |final - AI| in marks
     * @param mostChangedType   question type the teacher changed most often, or null
     */
    public record Agreement(int questions, double agreementPercent, double averageChange,
                            List<TypeAgreement> byType, String mostChangedType) {

        /** "Teacher agreed with AI on 87% of answers; DIAGRAM questions changed most often." */
        public String sentence() {
            if (questions == 0) {
                return "No reviewed sheets yet: approve or edit some sheets to measure how accurate the AI is.";
            }
            String s = String.format("Teacher agreed with the AI on %.0f%% of %d answers (average change %.2f marks)",
                    agreementPercent, questions, averageChange);
            return mostChangedType == null ? s + "." : s + "; " + mostChangedType + " questions changed most often.";
        }
    }

    public record TypeAgreement(QuestionType type, int questions, double agreementPercent, double averageChange) {
    }
}
