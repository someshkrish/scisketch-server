package com.scisketch.render.security.apitoken;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ApiScopeTest {

    @Test
    void exactMatchSatisfies() {
        assertTrue(ApiScope.satisfies(Set.of("sketch:read"), "sketch:read"));
    }

    @Test
    void writeSatisfiesReadOfTheSameResourceOnly() {
        assertTrue(ApiScope.satisfies(Set.of("sketch:write"), "sketch:read"));
        assertFalse(ApiScope.satisfies(Set.of("sketch:write"), "dataset:read"));
    }

    @Test
    void readNeverSatisfiesWrite() {
        assertFalse(ApiScope.satisfies(Set.of("sketch:read"), "sketch:write"));
    }

    @Test
    void deleteIsSeparateInBothDirections() {
        assertFalse(ApiScope.satisfies(Set.of("sketch:write"), "sketch:delete"));
        assertFalse(ApiScope.satisfies(Set.of("sketch:delete"), "sketch:read"));
        assertFalse(ApiScope.satisfies(Set.of("sketch:delete"), "sketch:write"));
    }

    @Test
    void everyDeleteScopeIsFlaggedDestructive() {
        for (ApiScope s : ApiScope.values()) {
            assertTrue(s.value().endsWith(":delete") == s.destructive(), s.value());
        }
    }

    @Test
    void unknownScopeIsNotInTheCatalogue() {
        assertFalse(ApiScope.allValues().contains("admin:everything"));
    }
}
