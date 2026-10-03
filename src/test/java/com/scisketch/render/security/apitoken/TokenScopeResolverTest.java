package com.scisketch.render.security.apitoken;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TokenScopeResolverTest {

    @Test
    void hardDeniedPrefixesCoverAdminInternalAccountsCloudAndOrgs() {
        assertTrue(TokenScopeResolver.isHardDenied("/admin/v1/users"));
        assertTrue(TokenScopeResolver.isHardDenied("/internal/callbacks/exports"));
        assertTrue(TokenScopeResolver.isHardDenied("/accounts/v1/tokens"));
        assertTrue(TokenScopeResolver.isHardDenied("/cloud/v1/connections"));
        assertTrue(TokenScopeResolver.isHardDenied("/organizations/v1/me/memberships"));
    }

    @Test
    void ordinaryAppRoutesAreNotHardDenied() {
        assertFalse(TokenScopeResolver.isHardDenied("/sketch/v1/list"));
        assertFalse(TokenScopeResolver.isHardDenied("/datasets"));
        assertFalse(TokenScopeResolver.isHardDenied("/graphs"));
    }
}
