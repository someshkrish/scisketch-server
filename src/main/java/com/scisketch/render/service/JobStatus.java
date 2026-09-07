package com.scisketch.render.service;

import java.util.Locale;
import java.util.Optional;

/**
 * The three states an async job reports over its lifetime: RUNNING -> COMPLETED|FAILED.
 *
 * Shared between {@code InternalCallbackController}'s export and thumbnail callback
 * handlers, which previously each parsed the raw {@code status} string with their own
 * ad-hoc case-insensitive comparison ({@code status.toUpperCase().equals("RUNNING")} in one
 * handler, {@code "COMPLETED".equalsIgnoreCase(status)} in the other) -- functionally
 * equivalent but needlessly duplicated, and easy to drift apart. One parser, used everywhere
 * a caller reports this status vocabulary.
 *
 * Mirrors the Python side's {@code app.schemas.enums.JobStatus} (scisketch-platform) --
 * same three values, same case-insensitive acceptance on input, though this side never emits
 * the enum itself (only ever compares against what a caller sent).
 */
public enum JobStatus {
    RUNNING,
    COMPLETED,
    FAILED;

    /** Case-insensitive parse; empty if {@code raw} is null/blank/unrecognized. */
    public static Optional<JobStatus> fromString(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(JobStatus.valueOf(raw.toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
