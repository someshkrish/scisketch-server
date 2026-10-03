package com.scisketch.render.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Sliding-window limit on image imports per user (default 10 per minute). Each import is a
 * headless-browser or matplotlib render on the platform and a file the user's storage pays for, so
 * an unbounded loop of imports is an easy way to exhaust both.
 *
 * <p>In-memory and per server instance: a restart clears it and N instances allow N times the
 * limit. That is enough to stop a runaway client; there is no shared rate-limiting infrastructure
 * in this codebase to reuse, and building one is out of scope here.</p>
 */
@Component
public class ImportRateLimiter {

    static final int DEFAULT_LIMIT = 10;
    static final Duration DEFAULT_WINDOW = Duration.ofMinutes(1);

    private final int limit;
    private final Duration window;
    private final Clock clock;
    private final ConcurrentHashMap<String, Deque<Long>> hits = new ConcurrentHashMap<>();

    @Autowired
    public ImportRateLimiter() {
        this(DEFAULT_LIMIT, DEFAULT_WINDOW, Clock.systemUTC());
    }

    ImportRateLimiter(int limit, Duration window, Clock clock) {
        this.limit = limit;
        this.window = window;
        this.clock = clock;
    }

    /** Records one attempt for the user, or throws 429 if they are over the limit within the window. */
    public void check(String userId) {
        long now = clock.millis();
        long cutoff = now - window.toMillis();
        Deque<Long> deque = hits.computeIfAbsent(userId, k -> new ArrayDeque<>());
        synchronized (deque) {
            while (!deque.isEmpty() && deque.peekFirst() <= cutoff) {
                deque.pollFirst();
            }
            if (deque.size() >= limit) {
                throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                        "Too many imports. Please wait a moment and try again.");
            }
            deque.addLast(now);
        }
    }
}
