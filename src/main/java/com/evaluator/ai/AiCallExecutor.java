package com.evaluator.ai;

import com.evaluator.db.AiCallLogRepository;
import com.evaluator.db.AiCallLogRepository.AiCallLog;
import dev.langchain4j.exception.AuthenticationException;
import dev.langchain4j.exception.HttpException;
import dev.langchain4j.exception.InternalServerException;
import dev.langchain4j.exception.RateLimitException;
import dev.langchain4j.exception.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Instant;
import java.util.function.IntFunction;

/**
 * Runs every AI call with the same safety rules:
 * <ol>
 *   <li>wait for the rate limiter;</li>
 *   <li>cut-off or invalid JSON → retry ONCE with a higher output-token limit, then give up
 *       (the caller marks the question "needs manual check");</li>
 *   <li>HTTP 429 per-minute limit, timeouts and server errors → exponential backoff
 *       (5 s, 10 s, 20 s ...), up to {@code ai.backoff.maxRetries};</li>
 *   <li>daily quota used up → {@link QuotaExhaustedException}, so the batch pauses instead of
 *       failing sheets. A 429 that keeps coming back after all retries is treated the same way;</li>
 *   <li>every response (or error) is stored in ai_call_log for debugging.</li>
 * </ol>
 */
public class AiCallExecutor {

    private static final Logger log = LoggerFactory.getLogger(AiCallExecutor.class);

    /** What kind of failure an exception is. */
    enum Failure { DAILY_QUOTA, RATE_LIMIT, TEMPORARY, AUTH, OTHER }

    private final AiCallLogRepository callLog;
    private final RateLimiter rateLimiter;
    private final int maxOutputTokens;
    private final int retryMaxOutputTokens;
    private final long initialBackoffMs;
    private final int maxRetries;
    private final Sleeper sleeper;
    private final Clock clock;

    public AiCallExecutor(AiCallLogRepository callLog, RateLimiter rateLimiter, int maxOutputTokens,
                          int retryMaxOutputTokens, long initialBackoffMs, int maxRetries,
                          Sleeper sleeper, Clock clock) {
        this.callLog = callLog;
        this.rateLimiter = rateLimiter;
        this.maxOutputTokens = maxOutputTokens;
        this.retryMaxOutputTokens = retryMaxOutputTokens;
        this.initialBackoffMs = initialBackoffMs;
        this.maxRetries = maxRetries;
        this.sleeper = sleeper;
        this.clock = clock;
    }

    /**
     * @param kind     "RUBRIC", "TRANSCRIBE" or "GRADE" (for the log)
     * @param examId   for the log, may be null
     * @param sheetId  for the log, may be null
     * @param call     the call to make, given the output-token limit to use
     */
    public <T> AiResult<T> call(String kind, Long examId, Long sheetId, IntFunction<AiResult<T>> call) {
        int tokens = maxOutputTokens;
        boolean tokensRaised = false;
        int retries = 0;

        while (true) {
            waitForRateLimiter();
            long start = clock.millis();
            try {
                AiResult<T> result = call.apply(tokens);
                record(kind, examId, sheetId, result.model(), result.rawJson(), result.finishReason(), null, start);
                return result;

            } catch (InvalidAiResponseException e) {
                record(kind, examId, sheetId, "?", e.rawResponse(), e.finishReason(), e.getMessage(), start);
                if (!tokensRaised) {
                    log.info("{} answer was cut off or invalid; retrying once with {} output tokens", kind,
                            retryMaxOutputTokens);
                    tokensRaised = true;
                    tokens = retryMaxOutputTokens;
                    continue;
                }
                throw new AiCallException("The AI returned an incomplete or invalid answer twice.", e.rawResponse(), e);

            } catch (AiCallException | QuotaExhaustedException e) {
                throw e;   // already classified (e.g. by the mock)

            } catch (RuntimeException e) {
                Failure failure = classify(e);
                record(kind, examId, sheetId, "?", null, null, failure + ": " + e.getMessage(), start);
                log.warn("{} call failed, classified as {}: {}", kind, failure, details(e));
                switch (failure) {
                    case DAILY_QUOTA -> throw dailyQuota();
                    case RATE_LIMIT, TEMPORARY -> {
                        if (retries < maxRetries) {
                            long wait = initialBackoffMs << retries;   // 5 s, 10 s, 20 s, ...
                            log.info("{} call failed ({}); waiting {} s before retry {}/{}", kind, failure,
                                    wait / 1000, retries + 1, maxRetries);
                            backoff(wait);
                            retries++;
                            continue;
                        }
                        if (failure == Failure.RATE_LIMIT) {
                            // Still rate-limited after every retry: almost certainly the daily quota.
                            throw dailyQuota();
                        }
                        throw new AiCallException("The AI service is not responding. Check the internet connection.", e);
                    }
                    case AUTH -> throw new AiCallException(
                            "The Gemini API key was rejected. Check the GEMINI_API_KEY environment variable.", e);
                    default -> throw new AiCallException("The AI call failed: " + shortMessage(e), e);
                }
            }
        }
    }

    /** Decides what kind of failure an exception is, by looking through its causes. */
    static Failure classify(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            String message = t.getMessage() == null ? "" : t.getMessage();
            boolean perDay = message.contains("PerDay") || message.toLowerCase().contains("per day");
            if (t instanceof RateLimitException) {
                return perDay ? Failure.DAILY_QUOTA : Failure.RATE_LIMIT;
            }
            if (t instanceof HttpException http) {
                int status = http.statusCode();
                if (status == 429) {
                    return perDay ? Failure.DAILY_QUOTA : Failure.RATE_LIMIT;
                }
                if (status == 401 || status == 403) {
                    return Failure.AUTH;
                }
                if (status >= 500) {
                    return Failure.TEMPORARY;
                }
            }
            if (t instanceof AuthenticationException) {
                return Failure.AUTH;
            }
            if (t instanceof TimeoutException || t instanceof InternalServerException
                    || t instanceof java.io.IOException || t instanceof java.net.http.HttpTimeoutException) {
                return Failure.TEMPORARY;
            }
        }
        return Failure.OTHER;
    }

    private QuotaExhaustedException dailyQuota() {
        Instant reset = QuotaExhaustedException.nextDailyReset(clock.instant());
        return new QuotaExhaustedException("Daily AI quota used up", reset);
    }

    private void waitForRateLimiter() {
        try {
            rateLimiter.acquire();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AiCallException("Stopped while waiting for the rate limiter", e);
        }
    }

    private void backoff(long millis) {
        try {
            sleeper.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AiCallException("Stopped while waiting to retry", e);
        }
    }

    private void record(String kind, Long examId, Long sheetId, String model, String raw, String finish,
                        String error, long start) {
        try {
            callLog.insert(new AiCallLog(examId, sheetId, kind, model, raw, finish, error,
                    clock.millis() - start, clock.instant()));
        } catch (RuntimeException e) {
            log.warn("Could not store AI call log", e);   // logging must never break grading
        }
    }

    /** Every message in the cause chain (the API's error body is usually in a cause), up to 1500 chars. */
    private static String details(Throwable e) {
        StringBuilder sb = new StringBuilder();
        for (Throwable t = e; t != null && sb.length() < 1500; t = t.getCause()) {
            sb.append(t.getClass().getSimpleName()).append(": ").append(t.getMessage()).append(" | ");
        }
        return sb.length() > 1500 ? sb.substring(0, 1500) + "..." : sb.toString();
    }

    private static String shortMessage(Throwable e) {
        String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        return m.length() > 200 ? m.substring(0, 200) + "..." : m;
    }
}
