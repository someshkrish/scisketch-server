package com.scisketch.render.service;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ImportRateLimiterTest {

    /** A clock the test moves by hand. */
    private static final class ManualClock extends Clock {
        final AtomicLong now = new AtomicLong(1_000_000);
        @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return Instant.ofEpochMilli(now.get()); }
        @Override public long millis() { return now.get(); }
    }

    @Test
    void allowsUpToTheLimitThenRefusesWith429() {
        ImportRateLimiter limiter = new ImportRateLimiter(3, Duration.ofMinutes(1), new ManualClock());
        for (int i = 0; i < 3; i++) {
            assertDoesNotThrow(() -> limiter.check("u1"));
        }
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> limiter.check("u1"));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, ex.getStatusCode());
    }

    @Test
    void theWindowSlidesSoOldHitsStopCounting() {
        ManualClock clock = new ManualClock();
        ImportRateLimiter limiter = new ImportRateLimiter(2, Duration.ofMinutes(1), clock);
        limiter.check("u1");
        clock.now.addAndGet(30_000);
        limiter.check("u1");
        assertThrows(ResponseStatusException.class, () -> limiter.check("u1"));
        clock.now.addAndGet(31_000); // the first hit is now older than a minute
        assertDoesNotThrow(() -> limiter.check("u1"));
        assertThrows(ResponseStatusException.class, () -> limiter.check("u1"));
    }

    @Test
    void usersAreLimitedIndependently() {
        ImportRateLimiter limiter = new ImportRateLimiter(1, Duration.ofMinutes(1), new ManualClock());
        limiter.check("u1");
        assertDoesNotThrow(() -> limiter.check("u2"));
        assertThrows(ResponseStatusException.class, () -> limiter.check("u1"));
    }

    @Test
    void aRefusedAttemptDoesNotExtendTheLockout() {
        ManualClock clock = new ManualClock();
        ImportRateLimiter limiter = new ImportRateLimiter(1, Duration.ofMinutes(1), clock);
        limiter.check("u1");
        for (int i = 0; i < 5; i++) {
            clock.now.addAndGet(5_000);
            assertThrows(ResponseStatusException.class, () -> limiter.check("u1"));
        }
        clock.now.addAndGet(40_000); // 65s after the only accepted hit
        assertDoesNotThrow(() -> limiter.check("u1"));
    }
}
