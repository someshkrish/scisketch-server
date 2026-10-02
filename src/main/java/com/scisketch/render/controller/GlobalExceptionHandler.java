package com.scisketch.render.controller;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import java.util.Map;

/**
 * Single place that shapes every error body the API returns: {@code {"error": "...", "code": "..."}}.
 * Unexpected failures (serialization errors, NPEs, DB errors ...) are logged in full on the server
 * and surface to clients only as a neutral {@link #INTERNAL_ERROR} -- never a stack trace or
 * exception message. Spring MVC's own 4xx exceptions (bad params, wrong method, ...) keep their
 * status and their framework-authored, client-safe detail.
 *
 * MaxUploadSizeExceededException is thrown by Spring's multipart resolver while parsing the
 * request, before a handler method has been matched -- a controller-local @ExceptionHandler is
 * never consulted for it. Only a global @RestControllerAdvice sees exceptions raised this early.
 */
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger LOG = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    public static final String INTERNAL_ERROR = "INTERNAL_ERROR";
    private static final String INTERNAL_MESSAGE = "Something went wrong on our side. Please try again.";

    @Override
    protected ResponseEntity<Object> handleMaxUploadSizeExceededException(MaxUploadSizeExceededException ex,
                                                                          HttpHeaders headers, HttpStatusCode status,
                                                                          WebRequest request) {
        return new ResponseEntity<>(
                Map.of("error", "File is too large for the upload limit", "code", "PAYLOAD_TOO_LARGE"),
                headers, HttpStatus.PAYLOAD_TOO_LARGE);
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<?> handleForbidden() {
        return body(HttpStatus.FORBIDDEN, "FORBIDDEN", "You don't have permission to do that.");
    }

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<?> handleUnauthenticated() {
        return body(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "Please sign in again.");
    }

    /** Catch-all: anything not matched above or by ResponseEntityExceptionHandler. */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<?> handleUnexpected(Exception ex, HttpServletRequest request) {
        LOG.error("Unhandled exception on {} {}", request.getMethod(), request.getRequestURI(), ex);
        return body(HttpStatus.INTERNAL_SERVER_ERROR, INTERNAL_ERROR, INTERNAL_MESSAGE);
    }

    /** Re-shapes Spring MVC's own exceptions (ProblemDetail) into the same {error, code} body. */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception ex, Object payload, HttpHeaders headers,
                                                             HttpStatusCode status, WebRequest request) {
        if (status.is5xxServerError()) {
            LOG.error("Server error ({}) while handling request", status.value(), ex);
            return new ResponseEntity<>(Map.of("error", INTERNAL_MESSAGE, "code", INTERNAL_ERROR), headers, status);
        }
        String detail = payload instanceof ProblemDetail pd && pd.getDetail() != null ? pd.getDetail() : "Bad request";
        return new ResponseEntity<>(Map.of("error", detail, "code", "BAD_REQUEST"), headers, status);
    }

    private static ResponseEntity<Map<String, String>> body(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).body(Map.of("error", message, "code", code));
    }
}
