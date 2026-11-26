package com.evaluator.ai;

import com.evaluator.db.AiCallLogRepository;
import com.evaluator.db.Database;
import dev.langchain4j.exception.AuthenticationException;
import dev.langchain4j.exception.HttpException;
import dev.langchain4j.exception.RateLimitException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AiCallExecutorTest {

    private Database db;
    private AiCallLogRepository log;
    private final List<Long> sleeps = new ArrayList<>();
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-27T10:00:00Z"), ZoneOffset.UTC);

    @BeforeEach
    void setUp() {
        db = Database.openInMemory("exec-" + UUID.randomUUID());
        log = new AiCallLogRepository(db);
    }

    @AfterEach
    void tearDown() {
        db.close();
    }

    private AiCallExecutor executor() {
        return new AiCallExecutor(log, new RateLimiter(1000), 8192, 32768, 5000, 3, sleeps::add, clock);
    }

    private static AiResult<String> ok(int tokens) {
        return new AiResult<>("ok:" + tokens, "{\"raw\":true}", "test-model", "STOP", 1);
    }

    @Test
    void cutOffAnswerIsRetriedOnceWithMoreTokens() {
        List<Integer> tokensUsed = new ArrayList<>();

        AiResult<String> r = executor().call("GRADE", 1L, 2L, tokens -> {
            tokensUsed.add(tokens);
            if (tokensUsed.size() == 1) {
                throw new InvalidAiResponseException("cut off", "{\"partial", "LENGTH", null);
            }
            return ok(tokens);
        });

        assertEquals(List.of(8192, 32768), tokensUsed);
        assertEquals("ok:32768", r.value());
        assertEquals(2, log.findBySheet(2L).size(), "both the failed and the good response are logged");
        assertEquals("{\"partial", log.findBySheet(2L).get(0).rawResponse(), "raw text kept for debugging");
    }

    @Test
    void invalidTwiceGivesUp() {
        AtomicInteger calls = new AtomicInteger();

        AiCallException e = assertThrows(AiCallException.class, () -> executor().call("GRADE", 1L, 2L, tokens -> {
            calls.incrementAndGet();
            throw new InvalidAiResponseException("bad json", "not json", "STOP", null);
        }));

        assertEquals(2, calls.get());
        assertTrue(e.getMessage().contains("twice"));
    }

    @Test
    void perMinuteRateLimitBacksOffExponentially() {
        AtomicInteger calls = new AtomicInteger();

        AiResult<String> r = executor().call("TRANSCRIBE", 1L, 2L, tokens -> {
            if (calls.incrementAndGet() <= 2) {
                throw new RateLimitException(new HttpException(429, "Resource exhausted: requests per minute"));
            }
            return ok(tokens);
        });

        assertEquals("ok:8192", r.value());
        assertEquals(List.of(5000L, 10000L), sleeps, "5 s, then 10 s");
    }

    @Test
    void dailyQuotaPausesInsteadOfFailing() {
        String body = "{\"error\":{\"code\":429,\"status\":\"RESOURCE_EXHAUSTED\",\"details\":[{\"violations\":"
                + "[{\"quotaId\":\"GenerateRequestsPerDayPerProjectPerModel-FreeTier\"}]}]}}";

        QuotaExhaustedException e = assertThrows(QuotaExhaustedException.class, () ->
                executor().call("GRADE", 1L, 2L, tokens -> {
                    throw new RateLimitException(new HttpException(429, body));
                }));

        assertTrue(sleeps.isEmpty(), "no pointless retries against a daily quota");
        // Reset is the next midnight Pacific time (+2 min margin): 2026-11-28 00:02 PST = 08:02 UTC.
        assertEquals(Instant.parse("2026-11-28T08:02:00Z"), e.resetAt());
    }

    @Test
    void rateLimitThatNeverClearsIsTreatedAsDailyQuota() {
        assertThrows(QuotaExhaustedException.class, () -> executor().call("GRADE", 1L, 2L, tokens -> {
            throw new HttpException(429, "Too many requests");
        }));
        assertEquals(3, sleeps.size(), "tried the configured number of times first");
    }

    @Test
    void badApiKeyGivesAClearMessage() {
        AiCallException e = assertThrows(AiCallException.class, () -> executor().call("GRADE", 1L, 2L, tokens -> {
            throw new AuthenticationException("API key not valid");
        }));

        assertTrue(e.getMessage().contains("GEMINI_API_KEY"));
    }

    @Test
    void serverErrorsAreRetried() {
        AtomicInteger calls = new AtomicInteger();

        executor().call("GRADE", 1L, 2L, tokens -> {
            if (calls.incrementAndGet() == 1) {
                throw new HttpException(503, "Service unavailable");
            }
            return ok(tokens);
        });

        assertEquals(2, calls.get());
    }

    @Test
    void rateLimiterWaitsWhenTheMinuteIsFull() throws Exception {
        long[] now = {0};
        List<Long> waits = new ArrayList<>();
        RateLimiter limiter = new RateLimiter(2, () -> now[0], ms -> {
            waits.add(ms);
            now[0] += ms;
        });

        limiter.acquire();   // t = 0
        now[0] = 1_000;
        limiter.acquire();   // t = 1 s
        limiter.acquire();   // third in the same minute: must wait until t = 60 s

        assertEquals(1, waits.size());
        assertTrue(waits.get(0) >= 59_000 && waits.get(0) <= 59_100, "waited " + waits.get(0));
    }
}
