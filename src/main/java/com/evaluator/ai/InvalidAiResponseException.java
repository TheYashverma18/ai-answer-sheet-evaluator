package com.evaluator.ai;

/**
 * The AI answered, but the answer is unusable: cut off (hit the output-token limit) or not
 * valid JSON for the expected schema. {@link AiCallExecutor} retries once with a higher
 * token limit; a second failure becomes "needs manual check".
 */
public class InvalidAiResponseException extends RuntimeException {

    private final String rawResponse;
    private final String finishReason;

    public InvalidAiResponseException(String message, String rawResponse, String finishReason, Throwable cause) {
        super(message, cause);
        this.rawResponse = rawResponse;
        this.finishReason = finishReason;
    }

    public String rawResponse() {
        return rawResponse;
    }

    public String finishReason() {
        return finishReason;
    }
}
