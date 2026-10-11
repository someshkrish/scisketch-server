package com.scisketch.render.service;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * A revision operation that failed for a reason the user can act on. {@code code} is stable (the client maps
 * it to a translated message; MCP shows {@link #userMessage()}), the HTTP status says what kind of failure.
 */
public class RevisionException extends ResponseStatusException {
    private final String code;
    private final String userMessage;

    public RevisionException(HttpStatus status, String code, String userMessage) {
        super(status, code + ": " + userMessage);
        this.code = code;
        this.userMessage = userMessage;
    }

    public String code() {
        return code;
    }

    public String userMessage() {
        return userMessage;
    }
}
