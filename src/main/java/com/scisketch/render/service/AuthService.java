package com.scisketch.render.service;

import com.scisketch.render.filter.CurrentJwtContext;
import com.scisketch.render.modal.AuthProvider;
import com.scisketch.render.modal.FileAsset;
import com.scisketch.render.modal.FileCategory;
import com.scisketch.render.modal.MembershipStatus;
import com.scisketch.render.modal.Organization;
import com.scisketch.render.modal.Password;
import com.scisketch.render.modal.UserIdentity;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.OrgMembershipRepository;
import com.scisketch.render.repository.OrgStaffRepository;
import com.scisketch.render.repository.OrganizationRepository;
import com.scisketch.render.repository.PasswordRepository;
import com.scisketch.render.modal.UserSessionState;
import com.scisketch.render.repository.UserIdentityRepository;
import com.scisketch.render.repository.UserSessionStateRepository;
import com.scisketch.render.repository.UsersRepository;
import jakarta.transaction.Transactional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;

@Service
public class AuthService {
    private final UsersRepository usersRepository;
    private final PasswordRepository passwordRepository;
    private final UserIdentityRepository userIdentityRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtCookieService jwtCookieService;
    private final OrganizationService organizationService;
    private final OrgStaffRepository orgStaffRepository;
    private final OrgMembershipRepository orgMembershipRepository;
    private final OrganizationRepository organizationRepository;
    private final RevokedTokenService revokedTokenService;
    private final UserSessionStateRepository userSessionStateRepository;
    private final FileService fileService;
    private final ApiTokenService apiTokenService;

    @Value("${s3.bucket:protein-assets}")
    private String bucket;

    public AuthService(
            UsersRepository usersRepository,
            PasswordRepository passwordRepository,
            UserIdentityRepository userIdentityRepository,
            PasswordEncoder passwordEncoder,
            JwtCookieService jwtCookieService,
            OrganizationService organizationService,
            OrgStaffRepository orgStaffRepository,
            OrgMembershipRepository orgMembershipRepository,
            OrganizationRepository organizationRepository,
            RevokedTokenService revokedTokenService,
            UserSessionStateRepository userSessionStateRepository,
            FileService fileService,
            ApiTokenService apiTokenService) {
        this.usersRepository = usersRepository;
        this.passwordRepository = passwordRepository;
        this.userIdentityRepository = userIdentityRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtCookieService = jwtCookieService;
        this.organizationService = organizationService;
        this.orgStaffRepository = orgStaffRepository;
        this.orgMembershipRepository = orgMembershipRepository;
        this.organizationRepository = organizationRepository;
        this.revokedTokenService = revokedTokenService;
        this.userSessionStateRepository = userSessionStateRepository;
        this.apiTokenService = apiTokenService;
        this.fileService = fileService;
    }

    @Transactional
    public AuthSession registerManualAccount(String displayName, String email, String rawPassword) {
        String normalizedEmail = normalizeEmail(email);
        if (usersRepository.existsByEmailIgnoreCase(normalizedEmail)) {
            throw new IllegalArgumentException("An account already exists for this email.");
        }
        PasswordPolicy.validate(rawPassword, normalizedEmail, displayName);

        Users user = new Users();
        user.setDisplayName(blankToFallback(displayName, normalizedEmail));
        user.setEmail(normalizedEmail);
        user = usersRepository.save(user);

        createSessionStateFor(user);

        organizationService.createHomeOrgFor(user);
        user = usersRepository.save(user);

        Password password = new Password();
        password.setUser(user);
        password.setPasswordHash(passwordEncoder.encode(rawPassword));
        passwordRepository.save(password);

        UserIdentity identity = new UserIdentity();
        identity.setUser(user);
        identity.setProvider(AuthProvider.MANUAL);
        identity.setProviderUserId(normalizedEmail);
        identity.setProviderEmail(normalizedEmail);
        identity.setLastLoginAt(LocalDateTime.now());
        userIdentityRepository.save(identity);

        user.setLastLoginAt(LocalDateTime.now());
        usersRepository.save(user);

        return issueSession(user);
    }

    @Transactional
    public AuthSession providerLogin(String email, String displayName, String providerUserId, String providerStr, String avatarUrl) {
        String normalizedEmail = normalizeEmail(email);
        AuthProvider provider;
        try {
            provider = AuthProvider.valueOf(providerStr.toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid auth provider.");
        }

        Users user = usersRepository.findByEmailIgnoreCase(normalizedEmail).orElse(null);

        if (user == null) {
            user = new Users();
            user.setDisplayName(blankToFallback(displayName, normalizedEmail));
            user.setEmail(normalizedEmail);
            user.setProfileImageUrl(avatarUrl);
            user = usersRepository.save(user);

            createSessionStateFor(user);

            organizationService.createHomeOrgFor(user);
            user = usersRepository.save(user);

            UserIdentity identity = new UserIdentity();
            identity.setUser(user);
            identity.setProvider(provider);
            identity.setProviderUserId(providerUserId);
            identity.setProviderEmail(normalizedEmail);
            identity.setLastLoginAt(LocalDateTime.now());
            userIdentityRepository.save(identity);
        } else {
            // Check if identity linked
            boolean linked = userIdentityRepository.findByProviderAndProviderUserId(provider, providerUserId).isPresent();
            if (!linked) {
                UserIdentity identity = new UserIdentity();
                identity.setUser(user);
                identity.setProvider(provider);
                identity.setProviderUserId(providerUserId);
                identity.setProviderEmail(normalizedEmail);
                identity.setLastLoginAt(LocalDateTime.now());
                userIdentityRepository.save(identity);
            }
            // Update avatar if missing
            if ((user.getProfileImageUrl() == null || user.getProfileImageUrl().isBlank()) && avatarUrl != null) {
                user.setProfileImageUrl(avatarUrl);
                usersRepository.save(user);
            }
        }

        touchLogin(user, provider, providerUserId);
        return issueSession(user);
    }

    @Transactional
    public AuthSession login(String email, String rawPassword) {
        String normalizedEmail = normalizeEmail(email);
        Users user = usersRepository.findByEmailIgnoreCase(normalizedEmail)
                .orElseThrow(() -> new IllegalArgumentException("Invalid email or password."));

        Password password = passwordRepository.findById(user.getId())
                .orElseThrow(() -> new IllegalArgumentException("Invalid email or password."));

        if (!passwordEncoder.matches(rawPassword, password.getPasswordHash())) {
            throw new IllegalArgumentException("Invalid email or password.");
        }

        touchLogin(user, AuthProvider.MANUAL, normalizedEmail);
        return issueSession(user);
    }

    /**
     * Workspace picker's switch action — Chrome-profile-style, see
     * DOCUMENTATION.md §11. Verifies the caller actually has an ACTIVE
     * membership in the target org (never trusts the client's choice blindly),
     * updates lastActiveOrgId, and reissues the session cookie carrying the new
     * activeOrgId claim so the switch takes effect immediately, no re-login.
     *
     * Also revokes the token presented in THIS request (via RevokedTokenService,
     * keyed on its jti — see CurrentJwtContext) so it stops working the instant
     * it's superseded, rather than idling with a stale activeOrgId claim until
     * its natural expiry. Deliberately per-token, not a Users.sessionVersion
     * bump (that's logout's mechanism) — switching workspace in one tab must
     * not force every other open tab/device to re-login.
     */
    @Transactional
    public AuthSession switchActiveOrg(String userId, String orgId) {
        Users user = usersRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("User not found."));

        boolean isActiveMember = orgMembershipRepository
                .existsByOrg_IdAndUser_IdAndStatus(orgId, userId, MembershipStatus.ACTIVE);
        if (!isActiveMember) {
            throw new IllegalArgumentException("Not an active member of that organization.");
        }

        Organization org = organizationRepository.findById(orgId)
                .orElseThrow(() -> new IllegalArgumentException("Organization not found."));

        user.setLastActiveOrg(org);
        user = usersRepository.save(user);
        revokedTokenService.revoke(CurrentJwtContext.get());
        return issueSession(user);
    }

    /**
     * Backs Account Settings' password section -- one endpoint for both "set a password"
     * (an OAuth-only account with none yet) and "change password" (one already exists),
     * distinguished purely by whether a {@link Password} row already exists, not by two
     * separate API shapes. Setting a fresh password also registers a MANUAL identity if
     * the account doesn't have one yet (mirrors registerManualAccount), so `providers`
     * correctly reflects "email/password" as a usable sign-in method afterward, not just
     * a side-channel credential nobody else can see is there.
     *
     * Bumps sessionVersion exactly like logout() -- every other open session/device gets
     * signed out, standard practice after a password change -- but then immediately
     * reissues a session for the caller (like switchActiveOrg does) so the tab that just
     * changed the password doesn't also get logged out of itself.
     */
    @Transactional
    public AuthSession setOrChangePassword(String userId, String currentPassword, String newPassword) {
        Users user = usersRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("User not found."));

        PasswordPolicy.validate(newPassword, user.getEmail(), user.getDisplayName());

        var existingPassword = passwordRepository.findById(userId);
        if (existingPassword.isPresent()) {
            Password password = existingPassword.get();
            if (currentPassword == null || currentPassword.isBlank()
                    || !passwordEncoder.matches(currentPassword, password.getPasswordHash())) {
                throw new IllegalArgumentException("Current password is incorrect.");
            }
            password.setPasswordHash(passwordEncoder.encode(newPassword));
            passwordRepository.save(password);
        } else {
            Password password = new Password();
            password.setUser(user);
            password.setPasswordHash(passwordEncoder.encode(newPassword));
            passwordRepository.save(password);

            boolean hasManualIdentity = userIdentityRepository.findByUserOrderByCreatedAtAsc(user).stream()
                    .anyMatch(identity -> identity.getProvider() == AuthProvider.MANUAL);
            if (!hasManualIdentity) {
                UserIdentity identity = new UserIdentity();
                identity.setUser(user);
                identity.setProvider(AuthProvider.MANUAL);
                identity.setProviderUserId(user.getEmail());
                identity.setProviderEmail(user.getEmail());
                identity.setLastLoginAt(LocalDateTime.now());
                userIdentityRepository.save(identity);
            }
        }

        userSessionStateRepository.findById(userId).ifPresent(state -> {
            state.setSessionVersion(state.getSessionVersion() + 1);
            userSessionStateRepository.save(state);
        });
        // Personal access tokens (MCP) die with the credentials they were issued under. Plain
        // logout deliberately does NOT do this -- see MCP_INTEGRATION_PLAN.md §4.3.
        apiTokenService.revokeAllForUser(userId);

        return issueSession(user);
    }

    private static final long MAX_AVATAR_BYTES = 5L * 1024 * 1024;

    /** Backs Account Settings' profile-photo upload -- one endpoint for both first upload
     * and replace, distinguished by whether user.getAvatarFile() already exists, exactly
     * like SketchController.uploadThumbnail. A custom upload takes precedence over the
     * OAuth-provided profileImageUrl once set (see buildProfile). */
    @Transactional
    public AuthProfile uploadAvatar(String userId, MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("No file provided.");
        }
        String contentType = file.getContentType();
        if (contentType == null || !contentType.startsWith("image/")) {
            throw new IllegalArgumentException("Avatar must be an image file.");
        }
        if (file.getSize() > MAX_AVATAR_BYTES) {
            throw new IllegalArgumentException("Avatar must be 5MB or smaller.");
        }

        Users user = usersRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("User not found."));

        byte[] data;
        try {
            data = file.getBytes();
        } catch (IOException e) {
            throw new IllegalArgumentException("Could not read the uploaded file.");
        }

        String extension = switch (contentType) {
            case "image/png" -> "png";
            case "image/webp" -> "webp";
            case "image/gif" -> "gif";
            default -> "jpg";
        };
        String key = "avatars/" + userId + "/avatar." + extension;

        FileAsset avatarFile = user.getAvatarFile() == null
                ? fileService.upload(bucket, key, data, contentType, user, FileCategory.SYSTEM_USAGE)
                : fileService.update(user.getAvatarFile().getId(), data, contentType);

        user.setAvatarFile(avatarFile);
        usersRepository.save(user);

        return buildProfile(user);
    }

    @Transactional
    public void logout(String userId) {
        userSessionStateRepository.findById(userId).ifPresent(state -> {
            state.setSessionVersion(state.getSessionVersion() + 1);
            userSessionStateRepository.save(state);
        });
    }

    @Transactional
    public AuthProfile getProfile(String userId) {
        Users user = usersRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("User not found."));
        return buildProfile(user);
    }

    private AuthSession issueSession(Users user) {
        int sessionVersion = userSessionStateRepository.findById(user.getId())
                .map(UserSessionState::getSessionVersion)
                .orElse(0);
        String token = jwtCookieService.createToken(user, sessionVersion);
        return new AuthSession(token, buildProfile(user));
    }

    /** Every user gets exactly one of these, created alongside their Users row
     * at signup (both paths) -- see UserSessionState's doc for why it's a
     * separate table. */
    private void createSessionStateFor(Users user) {
        UserSessionState state = new UserSessionState();
        state.setUser(user);
        state.setSessionVersion(0);
        userSessionStateRepository.save(state);
    }

    private AuthProfile buildProfile(Users user) {
        List<String> providers = userIdentityRepository.findByUserOrderByCreatedAtAsc(user)
                .stream()
                .map(UserIdentity::getProvider)
                .distinct()
                .map(Enum::name)
                .toList();

        // Platform-wide UserRole.ADMIN is gone; this field is preserved for wire
        // compatibility with the client's existing `profile.role === 'ADMIN'`
        // check (gates the legacy admin nav link), now backed by org-scoped
        // OrgStaff for whichever org is active for this user.
        String activeOrgId = user.getLastActiveOrg() != null ? user.getLastActiveOrg().getId() : null;
        boolean isStaff = activeOrgId != null && orgStaffRepository.existsByOrg_IdAndUser_Id(activeOrgId, user.getId());

        String avatarUrl = user.getAvatarFile() != null
                ? "/api/s3/download/" + user.getAvatarFile().getId()
                : user.getProfileImageUrl();

        return new AuthProfile(
                user.getId(),
                user.getDisplayName(),
                user.getEmail(),
                avatarUrl,
                providers,
                isStaff ? "ADMIN" : "USER",
                passwordRepository.existsById(user.getId())
        );
    }

    private void touchLogin(Users user, AuthProvider provider, String providerUserId) {
        LocalDateTime now = LocalDateTime.now();
        user.setLastLoginAt(now);
        usersRepository.save(user);

        userIdentityRepository.findByProviderAndProviderUserId(provider, providerUserId)
                .ifPresent(identity -> {
                    identity.setLastLoginAt(now);
                    userIdentityRepository.save(identity);
                });
    }

    private String normalizeEmail(String email) {
        if (email == null || email.isBlank()) {
            throw new IllegalArgumentException("Email is required.");
        }
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private String blankToFallback(String displayName, String email) {
        if (displayName != null && !displayName.isBlank()) {
            return displayName.trim();
        }
        int split = email.indexOf('@');
        return split > 0 ? email.substring(0, split) : email;
    }

    public record AuthSession(String token, AuthProfile profile) {
    }

    public record AuthProfile(
            String id,
            String displayName,
            String email,
            String avatarUrl,
            List<String> providers,
            String role,
            boolean hasPassword) {
    }
}
