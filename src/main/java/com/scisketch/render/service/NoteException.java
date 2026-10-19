package com.scisketch.render.service;

import org.springframework.http.HttpStatus;

/**
 * A Notes rule was broken. {@code code} is stable and machine readable: the web client shows
 * {@code notes.error.<code>} from the i18n catalog, and MCP turns the message into a tool error.
 */
public class NoteException extends RuntimeException {
    private final HttpStatus status;
    private final String code;

    public NoteException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus status() { return status; }
    public String code() { return code; }

    static NoteException notFound(String code, String message) {
        return new NoteException(HttpStatus.NOT_FOUND, code, message);
    }

    static NoteException invalid(String code, String message) {
        return new NoteException(HttpStatus.BAD_REQUEST, code, message);
    }
}
