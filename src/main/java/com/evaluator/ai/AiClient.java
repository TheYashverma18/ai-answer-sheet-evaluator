package com.evaluator.ai;

import com.evaluator.ai.dto.GradingResponse;
import com.evaluator.ai.dto.RubricResponse;
import com.evaluator.ai.dto.TranscriptionResponse;
import com.evaluator.model.Question;

import java.awt.image.BufferedImage;
import java.util.List;

/**
 * Everything the app asks the AI. Two implementations:
 * <ul>
 *   <li>{@code GeminiAiClient}: real calls through LangChain4j (Milestone 3)</li>
 *   <li>{@link MockAiClient}: saved JSON fixtures, no network (mock mode / tests / safe demo)</li>
 * </ul>
 * The rest of the app only talks to this interface, so switching is one config flag.
 */
public interface AiClient {

    /** Reads the question paper and answer key (as page images) and drafts a rubric. */
    AiResult<RubricResponse> generateRubric(RubricRequest request);

    /** Step A: transcribe and locate answers. One page per call, or all pages in whole-sheet mode. */
    AiResult<TranscriptionResponse> transcribe(TranscriptionRequest request);

    /** Step B: grade some or all questions of one sheet in one call. */
    AiResult<GradingResponse> grade(GradingRequest request);

    /** A short name for logs and the status bar, e.g. "gemini-3.8-flash" or "mock". */
    String modelName();

    // ---- request types ---------------------------------------------------------------

    /** A rendered page image with its 1-based page number. */
    record PageImage(int pageNo, BufferedImage image) {
    }

    record RubricRequest(String subject, String teacherInstructions, double totalMarks,
                         List<PageImage> questionPaperPages, List<PageImage> answerKeyPages,
                         int maxOutputTokens) {

        public RubricRequest withMaxOutputTokens(int tokens) {
            return new RubricRequest(subject, teacherInstructions, totalMarks, questionPaperPages, answerKeyPages, tokens);
        }
    }

    /**
     * @param sheetKey            file name without ".pdf"; the mock uses it to pick fixtures
     * @param pages               one page (per-page mode) or all pages (whole-sheet mode)
     * @param questionPaperHint   question numbers + short texts, used only to guess unclear labels
     * @param maxOutputTokens     raised for the single retry after a cut-off response
     */
    record TranscriptionRequest(String sheetKey, List<PageImage> pages, String questionPaperHint,
                                int maxOutputTokens) {

        public TranscriptionRequest withMaxOutputTokens(int tokens) {
            return new TranscriptionRequest(sheetKey, pages, questionPaperHint, tokens);
        }
    }

    /**
     * @param sheetKey  file name without ".pdf"
     * @param items     one entry per rubric question to grade
     */
    record GradingRequest(String sheetKey, String subject, String teacherInstructions,
                          List<GradingItem> items, int maxOutputTokens) {

        public GradingRequest withMaxOutputTokens(int tokens) {
            return new GradingRequest(sheetKey, subject, teacherInstructions, items, tokens);
        }
    }

    /**
     * Everything needed to grade one attempt at one question.
     *
     * @param key               what the AI must echo back as "question": the label ("3a"), or
     *                          "3a#2" for a second attempt at the same question
     * @param transcript        the student's answer with item IDs, e.g. "[p1-q1-i1] (TEXT) ..."
     * @param answerCrops       image crops of the answer regions (judged visually, not only as text)
     * @param referenceDiagram  crop from the answer key, or null
     */
    record GradingItem(String key, Question question, String transcript, List<BufferedImage> answerCrops,
                       BufferedImage referenceDiagram) {

        /** "3a#2" → "3a". */
        public static String labelOf(String key) {
            int hash = key.indexOf('#');
            return hash < 0 ? key : key.substring(0, hash);
        }
    }
}
