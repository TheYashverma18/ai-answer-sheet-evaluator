package com.evaluator.ai;

/**
 * An AI response plus what we need for debugging: the raw JSON text (stored in the DB),
 * the model name, the finish reason and how long the call took.
 *
 * @param value         the parsed response
 * @param rawJson       the exact text the model returned
 * @param finishReason  e.g. "STOP", or "MAX_TOKENS" when the output was cut off
 */
public record AiResult<T>(T value, String rawJson, String model, String finishReason, long durationMs) {
}
