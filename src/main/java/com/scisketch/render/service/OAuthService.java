package com.scisketch.render.service;

import com.scisketch.render.modal.ApiToken;
import com.scisketch.render.modal.MembershipStatus;
import com.scisketch.render.modal.OAuthAuthCode;
import com.scisketch.render.modal.OAuthClient;
import com.scisketch.render.repository.ApiTokenRepository;
import com.scisketch.render.repository.OAuthAuthCodeRepository;
import com.scisketch.render.repository.OAuthClientRepository;
import com.scisketch.render.repository.OrgMembershipRepository;
import com.scisketch.render.repository.OrganizationRepository;
import com.scisketch.render.repository.UsersRepository;
import com.scisketch.render.security.apitoken.ApiScope;
import com.scisketch.render.security.oauth.OAuthException;
import com.scisketch.render.security.oauth.OAuthProperties;
import com.scisketch.render.security.oauth.OAuthRedirects;
import com.scisketch.render.security.oauth.Pkce;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.UriComponentsBuilder;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.logging.Logger;
import java.util.stream.Collectors;

/**
 * The OAuth 2.1 authorization server: validates an app's request, turns a user's approval into a
 * one-time code, and exchanges that code (and later refresh tokens) for tokens. A granted
 * connection is an {@code api_tokens} row of kind OAUTH, so the existing token filter, scopes,
 * org pin, audit and revocation all apply unchanged. Delete scopes can never be granted here.
 */
@Service
public class OAuthService {
    private static final Logger LOGGER = Logger.getLogger(OAuthService.class.getName());
    public static final String REFRESH_PREFIX = "scirt_";
    private static final String CODE_PREFIX = "scicode_";
    /** A refresh that arrives right after a rotation is most likely a lost response, not theft. */
    private static final Duration REPLAY_GRACE = Duration.ofSeconds(10);
    private static final int MAX_NAME = 100;
    private static final int MAX_STATE = 512;
    private static final SecureRandom RANDOM = new SecureRandom();

    /** Everything an app may ever be granted: every scope that is not a delete. */
    public static final Set<String> GRANTABLE_SCOPES = Arrays.stream(ApiScope.values())
            .filter(s -> !s.destructive()).map(ApiScope::value)
            .collect(Collectors.toCollection(LinkedHashSet::new));

    private final OAuthClientRepository clients;
    private final OAuthAuthCodeRepository codes;
    private final ApiTokenRepository tokens;
    private final UsersRepository users;
    private final OrganizationRepository orgs;
    private final OrgMembershipRepository memberships;
    private final OAuthProperties props;

    public OAuthService(OAuthClientRepository clients, OAuthAuthCodeRepository codes, ApiTokenRepository tokens,
            UsersRepository users, OrganizationRepository orgs, OrgMembershipRepository memberships,
            OAuthProperties props) {
        this.clients = clients;
        this.codes = codes;
        this.tokens = tokens;
        this.users = users;
        this.orgs = orgs;
        this.memberships = memberships;
        this.props = props;
    }

    // ---------------------------------------------------------------- requests and records

    public record AuthorizeRequest(String clientId, String redirectUri, String scope, String responseType,
            String codeChallenge, String codeChallengeMethod, String state, String resource) {
    }

    /** An authorization request that passed every check. {@code offeredScopes} is what the user may approve. */
    public record ValidatedRequest(OAuthClient client, String redirectUri, Set<String> offeredScopes,
            String codeChallenge, String state, String resource) {
    }

    public record TokenResponse(String accessToken, String refreshToken, long expiresInSeconds, String scope) {
    }

    // ---------------------------------------------------------------- authorization step

    @Transactional(readOnly = true)
    public ValidatedRequest validate(AuthorizeRequest req) {
        if (req.clientId() == null || req.clientId().isBlank()) {
            throw OAuthException.badRequest("invalid_request", "client_id is required.");
        }
        OAuthClient client = clients.findById(req.clientId())
                .orElseThrow(() -> OAuthException.badRequest("invalid_request", "Unknown application."));

        List<String> registered = client.getRedirectUriList();
        String redirectUri = req.redirectUri();
        if (redirectUri == null || redirectUri.isBlank()) {
            if (registered.size() != 1) {
                throw OAuthException.badRequest("invalid_request", "redirect_uri is required.");
            }
            redirectUri = registered.get(0);
        } else if (!OAuthRedirects.matches(registered, redirectUri)) {
            // Never redirect to a URI the app did not register: that would be an open redirect.
            throw OAuthException.badRequest("invalid_request", "redirect_uri is not registered for this application.");
        }

        // From here on the app and its redirect URI are verified, so errors may be returned to the app.
        String state = req.state() != null && req.state().length() <= MAX_STATE ? req.state() : null;
        if (req.state() != null && state == null) {
            throw OAuthException.badRequest("invalid_request", "state is too long.").redirectTo(redirectUri, null);
        }
        if (!"code".equals(req.responseType())) {
            throw OAuthException.badRequest("unsupported_response_type", "Only response_type=code is supported.")
                    .redirectTo(redirectUri, state);
        }
        if (!"S256".equals(req.codeChallengeMethod()) || !Pkce.isValidChallenge(req.codeChallenge())) {
            throw OAuthException.badRequest("invalid_request", "PKCE with code_challenge_method=S256 is required.")
                    .redirectTo(redirectUri, state);
        }
        if (req.resource() != null && !req.resource().isBlank() && !sameResource(req.resource())) {
            throw OAuthException.badRequest("invalid_target", "Unknown resource.").redirectTo(redirectUri, state);
        }

        Set<String> allowed = new LinkedHashSet<>(client.getMaxScopeSet());
        allowed.retainAll(GRANTABLE_SCOPES);
        Set<String> offered = new LinkedHashSet<>();
        if (req.scope() == null || req.scope().isBlank()) {
            offered.addAll(allowed);
        } else {
            for (String s : req.scope().trim().split("\\s+")) {
                if (allowed.contains(s)) {
                    offered.add(s);
                }
            }
        }
        if (offered.isEmpty()) {
            throw OAuthException.badRequest("invalid_scope", "None of the requested permissions can be granted to this application.")
                    .redirectTo(redirectUri, state);
        }
        return new ValidatedRequest(client, redirectUri, offered, req.codeChallenge(), state,
                req.resource() == null || req.resource().isBlank() ? null : req.resource());
    }

    /**
     * The user approved: freeze the decision into a one-time code. {@code chosenScopes} may only
     * narrow what was offered, and the user must belong to the workspace they picked.
     */
    @Transactional
    public String issueCode(String userId, String orgId, ValidatedRequest request, Set<String> chosenScopes) {
        if (chosenScopes == null || chosenScopes.isEmpty() || !request.offeredScopes().containsAll(chosenScopes)) {
            throw OAuthException.badRequest("invalid_scope", "Choose at least one of the requested permissions.");
        }
        if (orgId == null || !memberships.existsByOrg_IdAndUser_IdAndStatus(orgId, userId, MembershipStatus.ACTIVE)) {
            throw OAuthException.badRequest("access_denied", "You are not an active member of that workspace.");
        }
        String code = CODE_PREFIX + randomToken();
        LocalDateTime now = LocalDateTime.now();
        codes.save(new OAuthAuthCode(hash(code), request.client().getClientId(), userId, orgId,
                String.join(" ", chosenScopes), request.redirectUri(), request.codeChallenge(), request.resource(),
                now.plusSeconds(props.codeSeconds())));
        request.client().setLastUsedAt(now);
        clients.save(request.client());
        return code;
    }

    /** {@code redirectUri} plus the given query parameters (and {@code iss}, RFC 9207), properly encoded. */
    public String redirectUrl(String redirectUri, String state, Map<String, String> params) {
        UriComponentsBuilder b = UriComponentsBuilder.fromUriString(redirectUri);
        new LinkedHashMap<>(params).forEach(b::queryParam);
        if (state != null) {
            b.queryParam("state", state);
        }
        b.queryParam("iss", props.issuer());
        return b.build().encode().toUriString();
    }

    // ---------------------------------------------------------------- token endpoint

    @Transactional(noRollbackFor = OAuthException.class)
    public TokenResponse exchangeCode(String clientId, String code, String redirectUri, String verifier, String resource) {
        OAuthClient client = requireClient(clientId);
        if (code == null || code.isBlank()) {
            throw OAuthException.badRequest("invalid_request", "code is required.");
        }
        if (resource != null && !resource.isBlank() && !sameResource(resource)) {
            throw OAuthException.badRequest("invalid_target", "Unknown resource.");
        }
        String codeHash = hash(code);
        OAuthAuthCode stored = codes.findById(codeHash)
                .orElseThrow(() -> OAuthException.invalidGrant("Authorization code is invalid or expired."));

        if (stored.getUsedAt() != null) {
            // A code is single-use. Seeing it twice means it leaked: kill whatever it produced.
            if (stored.getIssuedTokenId() != null) {
                tokens.findById(stored.getIssuedTokenId()).ifPresent(t -> {
                    t.setRevokedAt(LocalDateTime.now());
                    tokens.save(t);
                });
            }
            LOGGER.warning("OAuth authorization code replayed for client " + clientId);
            throw OAuthException.invalidGrant("Authorization code was already used.");
        }
        LocalDateTime now = LocalDateTime.now();
        if (!stored.getExpiresAt().isAfter(now)
                || !stored.getClientId().equals(client.getClientId())
                || !stored.getRedirectUri().equals(redirectUri)
                || !Pkce.verify(verifier, stored.getCodeChallenge())) {
            throw OAuthException.invalidGrant("Authorization code is invalid or expired.");
        }
        if (codes.markUsed(codeHash, now) != 1) {
            throw OAuthException.invalidGrant("Authorization code was already used.");
        }
        if (!memberships.existsByOrg_IdAndUser_IdAndStatus(stored.getOrgId(), stored.getUserId(), MembershipStatus.ACTIVE)) {
            throw OAuthException.invalidGrant("The account no longer belongs to that workspace.");
        }

        // A fresh approval replaces the app's earlier connection for the same account and workspace.
        tokens.revokeGrants(stored.getUserId(), client.getClientId(), stored.getOrgId(), now);
        revokeReRegisteredGrants(stored.getUserId(), stored.getOrgId(), client, now);

        ApiToken token = new ApiToken();
        token.setKind(ApiToken.KIND_OAUTH);
        token.setClientId(client.getClientId());
        token.setUser(users.getReferenceById(stored.getUserId()));
        token.setOrg(orgs.getReferenceById(stored.getOrgId()));
        token.setName(truncate(client.getClientName(), 60));
        token.setScopeSet(new LinkedHashSet<>(Arrays.asList(stored.getScopes().split(" "))));
        String access = ApiTokenService.generateSecret();
        String refresh = REFRESH_PREFIX + randomToken();
        applySecrets(token, access, refresh, now);
        token = tokens.save(token);
        codes.setIssuedToken(codeHash, token.getId());
        return respond(token, access, refresh, now);
    }

    /**
     * Apps register a brand-new client on every reconnect (claude.ai, Claude Desktop, Claude Code), so
     * the replace-by-client-id above never sees the old grant and Account settings lists the app twice.
     * A sibling is a self-registered client with the same name and the same redirect signature (the
     * port of a loopback redirect does not count). The same app connected from two machines on one
     * account is therefore one connection: the later approval replaces the earlier.
     */
    private void revokeReRegisteredGrants(String userId, String orgId, OAuthClient client, LocalDateTime now) {
        if (!OAuthClient.DYNAMIC.equals(client.getRegistration())) {
            return;
        }
        Set<String> mine = OAuthRedirects.signature(client.getRedirectUriList());
        List<String> siblings = clients.findByRegistrationAndClientNameIgnoreCaseAndClientIdNot(
                        OAuthClient.DYNAMIC, client.getClientName(), client.getClientId()).stream()
                .filter(c -> OAuthRedirects.signature(c.getRedirectUriList()).equals(mine))
                .map(OAuthClient::getClientId).toList();
        if (!siblings.isEmpty()) {
            tokens.revokeGrantsForClients(userId, siblings, orgId, now);
        }
    }

    @Transactional(noRollbackFor = OAuthException.class)
    public TokenResponse refresh(String clientId, String refreshToken) {
        OAuthClient client = requireClient(clientId);
        if (refreshToken == null || refreshToken.isBlank()) {
            throw OAuthException.badRequest("invalid_request", "refresh_token is required.");
        }
        String refreshHash = hash(refreshToken);
        Optional<ApiToken> found = tokens.findByRefreshHashForUpdate(refreshHash);
        if (found.isEmpty()) {
            tokens.findByPrevRefreshHash(refreshHash).ifPresent(this::handleReplay);
            throw OAuthException.invalidGrant("Refresh token is invalid or expired.");
        }
        ApiToken token = found.get();
        LocalDateTime now = LocalDateTime.now();
        boolean dead = token.getRevokedAt() != null
                || token.getRefreshExpiresAt() == null || !token.getRefreshExpiresAt().isAfter(now)
                || !client.getClientId().equals(token.getClientId())
                || token.getCreatedAt().plusDays(props.refreshMaxDays()).isBefore(now);
        if (dead || !memberships.existsByOrg_IdAndUser_IdAndStatus(token.getOrg().getId(), token.getUser().getId(), MembershipStatus.ACTIVE)) {
            throw OAuthException.invalidGrant("Refresh token is invalid or expired.");
        }
        String access = ApiTokenService.generateSecret();
        String refresh = REFRESH_PREFIX + randomToken();
        token.setPrevRefreshHash(token.getRefreshHash());
        token.setRefreshRotatedAt(now);
        applySecrets(token, access, refresh, now);
        // Rotation never extends a grant past its absolute lifetime.
        LocalDateTime hardStop = token.getCreatedAt().plusDays(props.refreshMaxDays());
        if (token.getRefreshExpiresAt().isAfter(hardStop)) {
            token.setRefreshExpiresAt(hardStop);
        }
        tokens.save(token);
        return respond(token, access, refresh, now);
    }

    /** RFC 7009: forget the grant behind this token. Silent for unknown tokens, as the RFC asks. */
    @Transactional
    public void revoke(String presented) {
        if (presented == null || presented.isBlank()) {
            return;
        }
        String h = hash(presented);
        Optional<ApiToken> found = presented.startsWith(REFRESH_PREFIX)
                ? tokens.findByRefreshHashForUpdate(h)
                : tokens.findByTokenHash(h);
        found.filter(ApiToken::isOAuth).ifPresent(t -> {
            if (t.getRevokedAt() == null) {
                t.setRevokedAt(LocalDateTime.now());
                tokens.save(t);
            }
        });
    }

    // ---------------------------------------------------------------- dynamic client registration

    @Transactional
    public OAuthClient register(String clientName, List<String> redirectUris) {
        if (redirectUris == null || redirectUris.isEmpty() || redirectUris.size() > OAuthRedirects.MAX_URIS) {
            throw OAuthException.badRequest("invalid_redirect_uri", "Provide between 1 and " + OAuthRedirects.MAX_URIS + " redirect URIs.");
        }
        List<String> validated = redirectUris.stream().map(OAuthRedirects::validateForRegistration).distinct().toList();
        if (clients.countByRegistration(OAuthClient.DYNAMIC) >= props.maxDynamicClients()) {
            throw new OAuthException(503, "temporarily_unavailable", "Application registration is temporarily unavailable.");
        }
        String name = cleanName(clientName);
        String id = "scic_" + randomToken().substring(0, 22);
        return clients.save(new OAuthClient(id, name, validated, OAuthClient.DYNAMIC, GRANTABLE_SCOPES));
    }

    /** Inserts or refreshes the one built-in client (the browser extension) from configuration. */
    @Transactional
    public void syncExtensionClient() {
        List<String> uris = props.extensionRedirectUris();
        if (uris.isEmpty()) {
            return;
        }
        Set<String> scopes = Arrays.stream(props.extensionScopes().trim().split("[\\s,]+"))
                .filter(GRANTABLE_SCOPES::contains).collect(Collectors.toCollection(LinkedHashSet::new));
        OAuthClient client = clients.findById(OAuthProperties.EXTENSION_CLIENT_ID).orElse(null);
        if (client == null) {
            clients.save(new OAuthClient(OAuthProperties.EXTENSION_CLIENT_ID, "SciSketch browser extension",
                    uris.stream().map(OAuthRedirects::validateForRegistration).toList(), OAuthClient.STATIC, scopes));
        } else {
            client.setRedirectUriList(uris.stream().map(OAuthRedirects::validateForRegistration).toList());
            client.setMaxScopeSet(scopes);
            clients.save(client);
        }
    }

    @Transactional(readOnly = true)
    public Optional<OAuthClient> findClient(String clientId) {
        return clientId == null ? Optional.empty() : clients.findById(clientId);
    }

    @Transactional(readOnly = true)
    public String clientName(String clientId) {
        return findClient(clientId).map(OAuthClient::getClientName).orElse(null);
    }

    // ---------------------------------------------------------------- internals

    private OAuthClient requireClient(String clientId) {
        if (clientId == null || clientId.isBlank()) {
            throw OAuthException.badRequest("invalid_request", "client_id is required.");
        }
        return clients.findById(clientId).orElseThrow(() -> OAuthException.invalidClient("Unknown client."));
    }

    private void handleReplay(ApiToken token) {
        LocalDateTime now = LocalDateTime.now();
        boolean justRotated = token.getRefreshRotatedAt() != null
                && token.getRefreshRotatedAt().plus(REPLAY_GRACE).isAfter(now);
        if (!justRotated && token.getRevokedAt() == null) {
            // An already-replaced refresh token came back late: assume it was stolen and end the grant.
            token.setRevokedAt(now);
            tokens.save(token);
            LOGGER.warning("OAuth refresh token reuse detected; grant " + token.getId() + " revoked");
        }
    }

    private void applySecrets(ApiToken token, String access, String refresh, LocalDateTime now) {
        token.setTokenHash(ApiTokenService.hash(access));
        token.setTokenPrefix(access.substring(0, ApiTokenService.PREFIX_DISPLAY_LENGTH));
        token.setExpiresAt(now.plusMinutes(props.accessTokenMinutes()));
        token.setRefreshHash(ApiTokenService.hash(refresh));
        token.setRefreshExpiresAt(now.plusDays(props.refreshTokenDays()));
    }

    private TokenResponse respond(ApiToken token, String access, String refresh, LocalDateTime now) {
        long seconds = Duration.between(now, token.getExpiresAt()).toSeconds();
        return new TokenResponse(access, refresh, seconds, String.join(" ", token.getScopeSet()));
    }

    private boolean sameResource(String resource) {
        String want = props.resourceUrl();
        String got = resource.endsWith("/") ? resource.substring(0, resource.length() - 1) : resource;
        return want.equals(got);
    }

    private static String cleanName(String raw) {
        String name = raw == null ? "" : raw.replaceAll("\\p{Cntrl}", " ").trim();
        if (name.isEmpty()) {
            return "Unnamed application";
        }
        return truncate(name, MAX_NAME);
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }

    private static String randomToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String hash(String secret) {
        return ApiTokenService.hash(secret);
    }
}
