package com.scisketch.render.security.oauth;

import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Sliding-window limiter for the OAuth endpoints that have no signed-in caller (register, token,
 * revoke), keyed by client address; in-memory and per instance like {@code ApiTokenRateLimiter}.
 */
@Component
public class OAuthRateLimiter {
    private static final int MAX_TRACKED_KEYS = 20_000;

    private final Clock clock;
    private final ConcurrentHashMap<String, Deque<Long>> hits = new ConcurrentHashMap<>();

    public OAuthRateLimiter() {
        this(Clock.systemUTC());
    }

    OAuthRateLimiter(Clock clock) {
        this.clock = clock;
    }

    /** Records one request; false when {@code key} has already used its {@code limit} within {@code window}. */
    public boolean tryAcquire(String key, int limit, Duration window) {
        long now = clock.millis();
        long cutoff = now - window.toMillis();
        if (hits.size() > MAX_TRACKED_KEYS) {
            hits.entrySet().removeIf(e -> {
                synchronized (e.getValue()) {
                    return e.getValue().isEmpty() || e.getValue().peekLast() < cutoff;
                }
            });
        }
        Deque<Long> window1 = hits.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (window1) {
            while (!window1.isEmpty() && window1.peekFirst() < cutoff) {
                window1.pollFirst();
            }
            if (window1.size() >= limit) {
                return false;
            }
            window1.addLast(now);
            return true;
        }
    }
}
