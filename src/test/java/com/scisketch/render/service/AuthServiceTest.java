package com.scisketch.render.service;

import com.scisketch.render.modal.UserIdentity;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.OrgMembershipRepository;
import com.scisketch.render.repository.OrgStaffRepository;
import com.scisketch.render.repository.OrganizationRepository;
import com.scisketch.render.repository.PasswordRepository;
import com.scisketch.render.repository.UserIdentityRepository;
import com.scisketch.render.repository.UserSessionStateRepository;
import com.scisketch.render.repository.UsersRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests (Mockito, no Spring context) for AuthService's signup paths --
 * specifically that a brand-new account always gets a home org, per
 * DOCUMENTATION.md §11 ("no individual-account type, signup always yields an
 * org"). No prior coverage existed for this service at all.
 */
class AuthServiceTest {

    private UsersRepository usersRepository;
    private UserIdentityRepository userIdentityRepository;
    private JwtCookieService jwtCookieService;
    private OrganizationService organizationService;
    private PasswordRepository passwordRepository;
    private ApiTokenService apiTokenService;
    private AuthService authService;

    @BeforeEach
    void setUp() {
        usersRepository = mock(UsersRepository.class);
        passwordRepository = mock(PasswordRepository.class);
        userIdentityRepository = mock(UserIdentityRepository.class);
        PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
        jwtCookieService = mock(JwtCookieService.class);
        organizationService = mock(OrganizationService.class);
        OrgStaffRepository orgStaffRepository = mock(OrgStaffRepository.class);
        OrgMembershipRepository orgMembershipRepository = mock(OrgMembershipRepository.class);
        OrganizationRepository organizationRepository = mock(OrganizationRepository.class);
        RevokedTokenService revokedTokenService = mock(RevokedTokenService.class);
        UserSessionStateRepository userSessionStateRepository = mock(UserSessionStateRepository.class);
        FileService fileService = mock(FileService.class);
        apiTokenService = mock(ApiTokenService.class);

        when(usersRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(userIdentityRepository.findByUserOrderByCreatedAtAsc(any())).thenReturn(List.of());
        when(userSessionStateRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(jwtCookieService.createToken(any(), anyInt())).thenReturn("token");

        authService = new AuthService(usersRepository, passwordRepository, userIdentityRepository,
                passwordEncoder, jwtCookieService, organizationService, orgStaffRepository,
                orgMembershipRepository, organizationRepository, revokedTokenService, userSessionStateRepository,
                fileService, apiTokenService);
    }

    @Test
    void registerManualAccountCreatesAHomeOrg() {
        when(usersRepository.existsByEmailIgnoreCase(any())).thenReturn(false);

        authService.registerManualAccount("Ada", "ada@example.com", "Tr0ub4dor&Zeta9");

        verify(organizationService).createHomeOrgFor(any(Users.class));
    }

    @Test
    void registerManualAccountRejectsAWeakPassword() {
        when(usersRepository.existsByEmailIgnoreCase(any())).thenReturn(false);

        assertThrows(IllegalArgumentException.class,
                () -> authService.registerManualAccount("Ada", "ada@example.com", "password123"));

        verify(organizationService, never()).createHomeOrgFor(any());
    }

    @Test
    void providerLoginForBrandNewUserCreatesAHomeOrg() {
        when(usersRepository.findByEmailIgnoreCase(any())).thenReturn(Optional.empty());

        authService.providerLogin("ada@example.com", "Ada", "provider-123", "GOOGLE", null);

        verify(organizationService).createHomeOrgFor(any(Users.class));
    }

    @Test
    void providerLoginForAnExistingUserDoesNotCreateAnotherHomeOrg() {
        Users existing = new Users();
        existing.setId("u1");
        existing.setEmail("ada@example.com");
        existing.setDisplayName("Ada");
        when(usersRepository.findByEmailIgnoreCase(any())).thenReturn(Optional.of(existing));
        when(userIdentityRepository.findByProviderAndProviderUserId(any(), any()))
                .thenReturn(Optional.of(new UserIdentity()));

        authService.providerLogin("ada@example.com", "Ada", "provider-123", "GOOGLE", null);

        verify(organizationService, never()).createHomeOrgFor(any());
    }

    @Test
    void changingThePasswordRevokesEveryApiToken() {
        Users user = new Users();
        user.setId("u1");
        user.setEmail("ada@example.com");
        user.setDisplayName("Ada");
        when(usersRepository.findById("u1")).thenReturn(Optional.of(user));
        when(passwordRepository.findById("u1")).thenReturn(Optional.empty()); // "set a password" path

        authService.setOrChangePassword("u1", null, "Tr0ub4dor&Zeta9");

        verify(apiTokenService).revokeAllForUser("u1");
    }
}
