package com.evaluator.ai;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.LongSupplier;

/**
 * Keeps us under the API's requests-per-minute limit ({@code ai.requestsPerMinute}).
 *
 * <p>Sliding window: we remember when each of the last N requests started. Before a new
 * request, if N requests already started in the last 60 seconds, we wait until the oldest
 * one is more than 60 seconds old.
 */
public class RateLimiter {

    private static final long WINDOW_MS = 60_000;

    private final int maxPerMinute;
    private final LongSupplier clock;     // current time in ms (replaceable in tests)
    private final Sleeper sleeper;
    private final Deque<Long> recent = new ArrayDeque<>();

    public RateLimiter(int maxPerMinute) {
        this(maxPerMinute, System::currentTimeMillis, Sleeper.SYSTEM);
    }

    public RateLimiter(int maxPerMinute, LongSupplier clock, Sleeper sleeper) {
        if (maxPerMinute <= 0) {
            throw new IllegalArgumentException("requestsPerMinute must be at least 1");
        }
        this.maxPerMinute = maxPerMinute;
        this.clock = clock;
        this.sleeper = sleeper;
    }

    /** Blocks until a request may be sent, then records it. Workers queue up here in turn. */
    public synchronized void acquire() throws InterruptedException {
        while (true) {
            long now = clock.getAsLong();
            while (!recent.isEmpty() && now - recent.peekFirst() >= WINDOW_MS) {
                recent.pollFirst();   // older than a minute: no longer counts
            }
            if (recent.size() < maxPerMinute) {
                recent.addLast(now);
                return;
            }
            sleeper.sleep(WINDOW_MS - (now - recent.peekFirst()) + 10);
        }
    }
}
