package com.evaluator.ai;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

/**
 * The daily API quota is used up. The batch pauses until {@link #resetAt()} and then
 * resumes by itself. Sheets are never marked FAILED because of this.
 */
public class QuotaExhaustedException extends RuntimeException {

    /** Google resets requests-per-day quotas at midnight Pacific time (Gemini rate-limit docs). */
    public static final ZoneId QUOTA_ZONE = ZoneId.of("America/Los_Angeles");

    private final Instant resetAt;

    public QuotaExhaustedException(String message, Instant resetAt) {
        super(message);
        this.resetAt = resetAt;
    }

    public Instant resetAt() {
        return resetAt;
    }

    /** The next midnight in Pacific time after {@code now}, plus a 2-minute safety margin. */
    public static Instant nextDailyReset(Instant now) {
        ZonedDateTime pacificNow = now.atZone(QUOTA_ZONE);
        LocalDate tomorrow = pacificNow.toLocalDate().plusDays(1);
        return ZonedDateTime.of(tomorrow, LocalTime.MIDNIGHT, QUOTA_ZONE).plusMinutes(2).toInstant();
    }
}
