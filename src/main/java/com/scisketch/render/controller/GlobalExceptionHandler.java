package com.scisketch.render.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import java.util.Map;

/**
 * MaxUploadSizeExceededException is thrown by Spring's multipart resolver
 * while parsing the request, before a handler method has been matched —
 * a controller-local @ExceptionHandler is never consulted for it (verified
 * live: it reaches DefaultHandlerExceptionResolver's generic, bodyless 413
 * instead). Only a global @RestControllerAdvice sees exceptions raised this
 * early, which is why this lives here rather than on S3Controller.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<?> handleTooLarge() {
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE)
                .body(Map.of("error", "File is too large for the upload limit"));
    }
}
