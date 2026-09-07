package com.scisketch.render.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JobStatusTest {

    @ParameterizedTest
    @ValueSource(strings = {"running", "RUNNING", "Running", "rUnNiNg"})
    void parsesRunningCaseInsensitively(String raw) {
        assertEquals(Optional.of(JobStatus.RUNNING), JobStatus.fromString(raw));
    }

    @ParameterizedTest
    @ValueSource(strings = {"completed", "COMPLETED", "Completed"})
    void parsesCompletedCaseInsensitively(String raw) {
        assertEquals(Optional.of(JobStatus.COMPLETED), JobStatus.fromString(raw));
    }

    @ParameterizedTest
    @ValueSource(strings = {"failed", "FAILED", "Failed"})
    void parsesFailedCaseInsensitively(String raw) {
        assertEquals(Optional.of(JobStatus.FAILED), JobStatus.fromString(raw));
    }

    @Test
    void unknownStatusIsEmpty() {
        assertTrue(JobStatus.fromString("PENDING").isEmpty());
        assertTrue(JobStatus.fromString("bogus").isEmpty());
    }

    @Test
    void nullOrBlankIsEmpty() {
        assertTrue(JobStatus.fromString(null).isEmpty());
        assertTrue(JobStatus.fromString("").isEmpty());
        assertTrue(JobStatus.fromString("   ").isEmpty());
    }
}
