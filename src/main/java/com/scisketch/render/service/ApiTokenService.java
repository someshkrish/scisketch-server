package com.scisketch.render.service;

import com.scisketch.render.modal.ApiToken;
import com.scisketch.render.modal.MembershipStatus;
import com.scisketch.render.modal.Organization;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.ApiTokenRepository;
import com.scisketch.render.repository.OrganizationRepository;
import com.scisketch.render.repository.OrgMembershipRepository;
import com.scisketch.render.repository.UsersRepository;
import com.scisketch.render.security.apitoken.ApiScope;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Issues, authenticates and revokes personal access tokens. The secret is shown exactly once, at
 * creation; only its SHA-256 is persisted (the secret is 256 bits of CSPRNG output, so a fast
 * hash is sound and lets the filter look it up directly).
 */
@Service
public class ApiTokenService {
    public static final String SECRET_PREFIX = "sk_sci_";
    static final int PREFIX_DISPLAY_LENGTH = 12;
    static final int MAX_ACTIVE_TOKENS_PER_USER = 20;
    static final int MAX_NAME_LENGTH = 60;
    static final int DEFAULT_EXPIRY_DAYS = 90;
    static final int MAX_EXPIRY_DAYS = 365;
    /** Don't write last_used on every request -- once a minute is plenty for a "last used" label. */
    private static final Duration TOUCH_INTERVAL = Duration.ofMinutes(1);

    private static final SecureRandom RANDOM = new SecureRandom();

    private final ApiTokenRepository apiTokenRepository;
    private final UsersRepository usersRepository;
    private final OrganizationRepository organizationRepository;
    private final OrgMembershipRepository orgMembershipRepository;

    public ApiTokenService(ApiTokenRepository apiTokenRepository,
            UsersRepository usersRepository,
            OrganizationRepository organizationRepository,
            OrgMembershipRepository orgMembershipRepository) {
        this.apiTokenRepository = apiTokenRepository;
        this.usersRepository = usersRepository;
        this.organizationRepository = organizationRepository;
        this.orgMembershipRepository = orgMembershipRepository;
    }

    public record CreatedToken(ApiToken token, String secret) {
    }

    @Transactional
    public CreatedToken create(String userId, String orgId, String name, Set<String> requestedScopes,
            Integer expiryDays) {
        Users user = usersRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User not found"));

        String cleanName = name == null ? "" : name.trim();
        if (cleanName.isEmpty() || cleanName.length() > MAX_NAME_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Token name is required (max " + MAX_NAME_LENGTH + " characters).");
        }

        Set<String> scopes = validateScopes(requestedScopes);

        int days = expiryDays == null ? DEFAULT_EXPIRY_DAYS : expiryDays;
        if (days < 1 || days > MAX_EXPIRY_DAYS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Expiry must be between 1 and " + MAX_EXPIRY_DAYS + " days.");
        }

        if (orgId == null || !orgMembershipRepository.existsByOrg_IdAndUser_IdAndStatus(orgId, userId, MembershipStatus.ACTIVE)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You are not an active member of that workspace.");
        }
        Organization org = organizationRepository.findById(orgId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Workspace not found"));

        LocalDateTime now = LocalDateTime.now();
        if (apiTokenRepository.countByUser_IdAndKindAndRevokedAtIsNullAndExpiresAtAfter(userId, ApiToken.KIND_PAT, now) >= MAX_ACTIVE_TOKENS_PER_USER) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Token limit reached (" + MAX_ACTIVE_TOKENS_PER_USER + "). Revoke an unused token first.");
        }

        String secret = generateSecret();
        ApiToken token = new ApiToken();
        token.setUser(user);
        token.setOrg(org);
        token.setName(cleanName);
        token.setTokenHash(hash(secret));
        token.setTokenPrefix(secret.substring(0, PREFIX_DISPLAY_LENGTH));
        token.setScopeSet(scopes);
        token.setExpiresAt(now.plusDays(days));
        token = apiTokenRepository.save(token);
        return new CreatedToken(token, secret);
    }

    /** The user's hand-made personal access tokens (approved apps are listed by {@link #listConnectedApps}). */
    @Transactional(readOnly = true)
    public List<ApiToken> list(String userId) {
        return apiTokenRepository.findByUser_IdAndKindAndRevokedAtIsNullOrderByCreatedAtDesc(userId, ApiToken.KIND_PAT);
    }

    /** Apps the user approved through OAuth, newest first. Revoking one uses {@link #revoke}. */
    @Transactional(readOnly = true)
    public List<ApiToken> listConnectedApps(String userId) {
        return apiTokenRepository.findByUser_IdAndKindAndRevokedAtIsNullOrderByCreatedAtDesc(userId, ApiToken.KIND_OAUTH);
    }

    @Transactional
    public void revoke(String userId, String tokenId) {
        ApiToken token = apiTokenRepository.findByIdAndUser_Id(tokenId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Token not found"));
        if (token.getRevokedAt() == null) {
            token.setRevokedAt(LocalDateTime.now());
            apiTokenRepository.save(token);
        }
    }

    /** Called when the owner's credentials change (password change) -- every token dies with them. */
    @Transactional
    public int revokeAllForUser(String userId) {
        return apiTokenRepository.revokeAllForUser(userId, LocalDateTime.now());
    }

    /** Looks a presented secret up; empty if unknown, revoked or expired. */
    @Transactional(readOnly = true)
    public Optional<ApiToken> authenticate(String secret) {
        if (secret == null || !secret.startsWith(SECRET_PREFIX)) {
            return Optional.empty();
        }
        return apiTokenRepository.findByTokenHash(hash(secret))
                .filter(t -> t.isActive(LocalDateTime.now()));
    }

    /** True if the token's owner is still an active member of the org the token is pinned to. */
    public boolean ownerStillInOrg(ApiToken token) {
        return orgMembershipRepository.existsByOrg_IdAndUser_IdAndStatus(
                token.getOrg().getId(), token.getUser().getId(), MembershipStatus.ACTIVE);
    }

    @Transactional
    public void touch(ApiToken token, String ip) {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime last = token.getLastUsedAt();
        if (last == null || last.isBefore(now.minus(TOUCH_INTERVAL))) {
            apiTokenRepository.touch(token.getId(), now, ip);
        }
    }

    static Set<String> validateScopes(Set<String> requested) {
        if (requested == null || requested.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Select at least one scope.");
        }
        Set<String> valid = ApiScope.allValues();
        Set<String> out = new LinkedHashSet<>();
        for (String scope : requested) {
            if (scope == null || !valid.contains(scope)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown scope: " + scope);
            }
            out.add(scope);
        }
        return out;
    }

    static String generateSecret() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return SECRET_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public static String hash(String secret) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(secret.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
