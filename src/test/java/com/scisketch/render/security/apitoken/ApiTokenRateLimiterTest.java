package com.scisketch.render.security.apitoken;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ApiTokenRateLimiterTest {

    /** A clock the test can move. */
    private static final class MovableClock extends Clock {
        final AtomicLong now = new AtomicLong(1_000_000);
        public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(java.time.ZoneId zone) { return this; }
        public Instant instant() { return Instant.ofEpochMilli(now.get()); }
    }

    @Test
    void blocksOnceTheStandardLimitIsReachedThenRecoversAfterTheWindow() {
        MovableClock clock = new MovableClock();
        ApiTokenRateLimiter limiter = new ApiTokenRateLimiter(3, 1, 5, clock);

        for (int i = 0; i < 3; i++) {
            assertTrue(limiter.tryAcquire("t1", "GET", "/sketch/v1/list"));
        }
        assertFalse(limiter.tryAcquire("t1", "GET", "/sketch/v1/list"));

        clock.now.addAndGet(61_000);
        assertTrue(limiter.tryAcquire("t1", "GET", "/sketch/v1/list"));
    }

    @Test
    void tokensAreLimitedIndependently() {
        ApiTokenRateLimiter limiter = new ApiTokenRateLimiter(1, 1, 5, new MovableClock());
        assertTrue(limiter.tryAcquire("t1", "GET", "/sketch/v1/list"));
        assertFalse(limiter.tryAcquire("t1", "GET", "/sketch/v1/list"));
        assertTrue(limiter.tryAcquire("t2", "GET", "/sketch/v1/list"));
    }

    @Test
    void expensiveRoutesUseTheStricterBucketWithoutConsumingTheStandardOne() {
        ApiTokenRateLimiter limiter = new ApiTokenRateLimiter(100, 1, 5, new MovableClock());
        assertTrue(limiter.tryAcquire("t1", "POST", "/chart/bar/base64"));
        assertFalse(limiter.tryAcquire("t1", "POST", "/chart/bar/base64"));
        assertTrue(limiter.tryAcquire("t1", "GET", "/sketch/v1/list"));
    }

    @Test
    void classifiesHeavyRoutes() {
        assertTrue(ApiTokenRateLimiter.isHeavy("POST", "/sketch/v1/abc/exports"));
        assertTrue(ApiTokenRateLimiter.isHeavy("POST", "/datasets/abc/analyses"));
        assertTrue(ApiTokenRateLimiter.isHeavy("POST", "/import/v1/slide"));
        assertFalse(ApiTokenRateLimiter.isHeavy("GET", "/sketch/v1/exports/abc"));
        assertFalse(ApiTokenRateLimiter.isHeavy("GET", "/sketch/v1/list"));
    }

    @Test
    void writeToolsHaveTheirOwnTighterBucket() {
        ApiTokenRateLimiter limiter = new ApiTokenRateLimiter(100, 100, 2, new MovableClock());
        assertTrue(limiter.tryAcquireWrite("t1"));
        assertTrue(limiter.tryAcquireWrite("t1"));
        assertFalse(limiter.tryAcquireWrite("t1"));
        assertTrue(limiter.tryAcquire("t1", "GET", "/sketch/v1/list"), "plain requests are unaffected");
        assertTrue(limiter.tryAcquireWrite("t2"), "other tokens are unaffected");
    }
}
