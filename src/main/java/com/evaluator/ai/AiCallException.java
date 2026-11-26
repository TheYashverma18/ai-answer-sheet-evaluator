package com.evaluator.ai;

/**
 * An AI call failed in a way that retrying won't fix right now
 * (invalid JSON twice, network down, bad request ...). The sheet is marked FAILED
 * or the question "needs manual check", with this message as the reason.
 */
public class AiCallException extends RuntimeException {

    /** The raw response text, if there was one (stored in ai_call_log). */
    private final String rawResponse;

    public AiCallException(String message, Throwable cause) {
        this(message, null, cause);
    }

    public AiCallException(String message, String rawResponse, Throwable cause) {
        super(message, cause);
        this.rawResponse = rawResponse;
    }

    public String rawResponse() {
        return rawResponse;
    }
}
