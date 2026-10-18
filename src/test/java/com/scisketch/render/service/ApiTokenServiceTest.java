package com.scisketch.render.service;

import com.scisketch.render.modal.ApiToken;
import com.scisketch.render.modal.MembershipStatus;
import com.scisketch.render.modal.Organization;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.ApiTokenRepository;
import com.scisketch.render.repository.OrgMembershipRepository;
import com.scisketch.render.repository.OrganizationRepository;
import com.scisketch.render.repository.UsersRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ApiTokenServiceTest {

    private ApiTokenRepository tokens;
    private OrgMembershipRepository memberships;
    private ApiTokenService service;

    @BeforeEach
    void setUp() {
        tokens = mock(ApiTokenRepository.class);
        UsersRepository users = mock(UsersRepository.class);
        OrganizationRepository orgs = mock(OrganizationRepository.class);
        memberships = mock(OrgMembershipRepository.class);
        service = new ApiTokenService(tokens, users, orgs, memberships);

        Users user = new Users();
        user.setId("u1");
        when(users.findById("u1")).thenReturn(Optional.of(user));
        when(orgs.findById("o1")).thenReturn(Optional.of(new Organization()));
        when(memberships.existsByOrg_IdAndUser_IdAndStatus("o1", "u1", MembershipStatus.ACTIVE)).thenReturn(true);
        when(tokens.save(any(ApiToken.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void createReturnsASecretAndStoresOnlyItsHash() {
        ApiTokenService.CreatedToken created = service.create("u1", "o1", "Claude", Set.of("sketch:read"), null);

        assertTrue(created.secret().startsWith("sk_sci_"));
        assertEquals(created.secret().substring(0, 12), created.token().getTokenPrefix());
        assertEquals(ApiTokenService.hash(created.secret()), created.token().getTokenHash());
        assertNotEquals(created.secret(), created.token().getTokenHash());
        assertTrue(created.token().getExpiresAt().isAfter(LocalDateTime.now().plusDays(89)));
    }

    @Test
    void secretsAreUnique() {
        assertNotEquals(ApiTokenService.generateSecret(), ApiTokenService.generateSecret());
    }

    @Test
    void rejectsUnknownOrEmptyScopes() {
        assertThrows(ResponseStatusException.class, () -> service.create("u1", "o1", "x", Set.of("nope:read"), null));
        assertThrows(ResponseStatusException.class, () -> service.create("u1", "o1", "x", Set.of(), null));
        assertThrows(ResponseStatusException.class, () -> service.create("u1", "o1", "x", null, null));
        verify(tokens, never()).save(any());
    }

    @Test
    void rejectsBadNameAndExpiry() {
        assertThrows(ResponseStatusException.class, () -> service.create("u1", "o1", "  ", Set.of("sketch:read"), null));
        assertThrows(ResponseStatusException.class, () -> service.create("u1", "o1", "x".repeat(61), Set.of("sketch:read"), null));
        assertThrows(ResponseStatusException.class, () -> service.create("u1", "o1", "x", Set.of("sketch:read"), 0));
        assertThrows(ResponseStatusException.class, () -> service.create("u1", "o1", "x", Set.of("sketch:read"), 366));
    }

    @Test
    void rejectsAnOrgTheUserIsNotAnActiveMemberOf() {
        assertThrows(ResponseStatusException.class, () -> service.create("u1", "other-org", "x", Set.of("sketch:read"), null));
        assertThrows(ResponseStatusException.class, () -> service.create("u1", null, "x", Set.of("sketch:read"), null));
    }

    @Test
    void enforcesTheActiveTokenCap() {
        when(tokens.countByUser_IdAndKindAndRevokedAtIsNullAndExpiresAtAfter(eq("u1"), eq("PAT"), any())).thenReturn(20L);
        assertThrows(ResponseStatusException.class, () -> service.create("u1", "o1", "x", Set.of("sketch:read"), null));
    }

    @Test
    void authenticateOnlyAcceptsOurPrefixAndActiveTokens() {
        assertTrue(service.authenticate(null).isEmpty());
        assertTrue(service.authenticate("Bearer-something").isEmpty());
        verify(tokens, never()).findByTokenHash(anyString());

        ApiToken revoked = new ApiToken();
        revoked.setExpiresAt(LocalDateTime.now().plusDays(1));
        revoked.setRevokedAt(LocalDateTime.now());
        when(tokens.findByTokenHash(ApiTokenService.hash("sk_sci_a"))).thenReturn(Optional.of(revoked));
        assertTrue(service.authenticate("sk_sci_a").isEmpty());

        ApiToken expired = new ApiToken();
        expired.setExpiresAt(LocalDateTime.now().minusMinutes(1));
        when(tokens.findByTokenHash(ApiTokenService.hash("sk_sci_b"))).thenReturn(Optional.of(expired));
        assertTrue(service.authenticate("sk_sci_b").isEmpty());

        ApiToken live = new ApiToken();
        live.setExpiresAt(LocalDateTime.now().plusDays(1));
        when(tokens.findByTokenHash(ApiTokenService.hash("sk_sci_c"))).thenReturn(Optional.of(live));
        assertFalse(service.authenticate("sk_sci_c").isEmpty());
    }

    @Test
    void revokeOfSomeoneElsesTokenIs404() {
        when(tokens.findByIdAndUser_Id("t1", "u2")).thenReturn(Optional.empty());
        assertThrows(ResponseStatusException.class, () -> service.revoke("u2", "t1"));
    }
}
