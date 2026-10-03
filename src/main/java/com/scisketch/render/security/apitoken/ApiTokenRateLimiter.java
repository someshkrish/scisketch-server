package com.scisketch.render.security.apitoken;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Sliding-window limit per API token, with a stricter bucket for expensive routes (chart renders,
 * exports, analyses, imports). In-memory and per instance, like {@code ImportRateLimiter}: enough
 * to stop a runaway agent loop, not a distributed quota.
 */
@Component
public class ApiTokenRateLimiter {
    private static final Duration WINDOW = Duration.ofMinutes(1);
    private static final int MAX_TRACKED_KEYS = 10_000;

    private final int standardLimit;
    private final int heavyLimit;
    private final int writeLimit;
    private final Clock clock;
    private final ConcurrentHashMap<String, Deque<Long>> hits = new ConcurrentHashMap<>();

    @Autowired
    public ApiTokenRateLimiter(
            @Value("${api-token.rate-limit.standard-per-minute:120}") int standardLimit,
            @Value("${api-token.rate-limit.heavy-per-minute:20}") int heavyLimit,
            @Value("${api-token.rate-limit.write-per-minute:30}") int writeLimit) {
        this(standardLimit, heavyLimit, writeLimit, Clock.systemUTC());
    }

    ApiTokenRateLimiter(int standardLimit, int heavyLimit, int writeLimit, Clock clock) {
        this.standardLimit = standardLimit;
        this.heavyLimit = heavyLimit;
        this.writeLimit = writeLimit;
        this.clock = clock;
    }

    /** Records one request; returns false if the token is over its limit for this bucket. */
    public boolean tryAcquire(String tokenId, String method, String path) {
        boolean heavy = isHeavy(method, path);
        return acquire(tokenId + (heavy ? ":heavy" : ":std"), heavy ? heavyLimit : standardLimit);
    }

    /** Records one expensive MCP tool call (a headless-browser or matplotlib render); shares the REST "heavy" bucket. */
    public boolean tryAcquireHeavy(String tokenId) {
        return acquire(tokenId + ":heavy", heavyLimit);
    }

    /** Records one data-changing MCP tool call; a separate, tighter bucket than plain requests. */
    public boolean tryAcquireWrite(String tokenId) {
        return acquire(tokenId + ":write", writeLimit);
    }

    private boolean acquire(String key, int limit) {
        long now = clock.millis();
        long cutoff = now - WINDOW.toMillis();

        if (hits.size() > MAX_TRACKED_KEYS) {
            hits.entrySet().removeIf(e -> {
                synchronized (e.getValue()) {
                    Long last = e.getValue().peekLast();
                    return last == null || last <= cutoff;
                }
            });
        }

        Deque<Long> deque = hits.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (deque) {
            while (!deque.isEmpty() && deque.peekFirst() <= cutoff) {
                deque.pollFirst();
            }
            if (deque.size() >= limit) {
                return false;
            }
            deque.addLast(now);
            return true;
        }
    }

    static boolean isHeavy(String method, String path) {
        if (path.startsWith("/chart/") || path.startsWith("/import/")) {
            return true;
        }
        boolean mutating = !"GET".equals(method) && !"HEAD".equals(method);
        return mutating && (path.contains("/exports") || path.contains("/analyses"));
    }
}
