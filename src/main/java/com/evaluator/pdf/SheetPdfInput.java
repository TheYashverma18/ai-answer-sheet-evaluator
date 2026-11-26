package com.evaluator.pdf;

import com.evaluator.model.AnswerBlock;
import com.evaluator.model.Question;
import com.evaluator.model.QuestionResult;

import java.awt.image.BufferedImage;
import java.util.List;
import java.util.Map;

/**
 * Everything the PDF writer needs for one student. Built by the export service from the DB;
 * the writer itself never touches the database.
 *
 * @param questions       rubric questions in question-paper order (Q1, Q2, ...)
 * @param results         one result per rubric question (by label)
 * @param pages           the student's pages: the SAME images that were sent to Gemini
 * @param blockQuestions  answer block id → rubric question label ("3a"); blocks not in the map
 *                        are not annotated
 */
public record SheetPdfInput(String examName, String studentName, String usn, List<Question> questions,
                            List<QuestionResult> results, List<PageInput> pages,
                            Map<String, String> blockQuestions, List<String> strengths,
                            List<String> improvements, boolean teacherChangedMarks) {

    /** One page of the student's answer sheet. */
    public record PageInput(int pageNo, BufferedImage image, List<AnswerBlock> blocks) {
    }
}
