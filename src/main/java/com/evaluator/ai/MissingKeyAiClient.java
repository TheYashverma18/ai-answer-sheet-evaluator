package com.evaluator.ai;

import com.evaluator.ai.dto.GradingResponse;
import com.evaluator.ai.dto.RubricResponse;
import com.evaluator.ai.dto.TranscriptionResponse;
import com.evaluator.config.AppConfig;

/**
 * Used when no GEMINI_API_KEY is set. The app still opens (exams, review, PDFs and analytics of
 * existing data all work), but every AI action stops with a clear message instead of producing
 * fake results.
 */
public class MissingKeyAiClient implements AiClient {

    public static final String MESSAGE = "No Gemini API key is set. Get a free key at "
            + "https://aistudio.google.com/apikey, " + AppConfig.keySetupStep()
            + ", then restart the app.";

    @Override
    public AiResult<RubricResponse> generateRubric(RubricRequest request) {
        throw new AiCallException(MESSAGE, null);
    }

    @Override
    public AiResult<TranscriptionResponse> transcribe(TranscriptionRequest request) {
        throw new AiCallException(MESSAGE, null);
    }

    @Override
    public AiResult<GradingResponse> grade(GradingRequest request) {
        throw new AiCallException(MESSAGE, null);
    }

    @Override
    public String modelName() {
        return "no-key";
    }
}
