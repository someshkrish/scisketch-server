package com.scisketch.render.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scisketch.render.modal.CloudExportTarget;
import com.scisketch.render.modal.CloudProvider;
import com.scisketch.render.modal.CloudStorageConnection;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.CloudExportTargetRepository;
import com.scisketch.render.repository.CloudStorageConnectionRepository;
import com.scisketch.render.security.TokenCipher;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Google Drive (and later OneDrive) OAuth connections, separate from login: incremental
 * consent for `drive.file` only. State is an HMAC-signed JSON payload binding userId,
 * returnTo and expiry (CSRF). Provider tokens are AES-256-GCM encrypted at rest via
 * TokenCipher and never returned by any endpoint except the deliberately short-lived
 * Picker access token (see CloudConnectionController#pickerConfig for why).
 */
@Service
public class CloudConnectionService {
    static final String GOOGLE_TOKEN_URL = "https://oauth2.googleapis.com/token";
    static final String GOOGLE_REVOKE_URL = "https://oauth2.googleapis.com/revoke";
    static final String DRIVE_FILE_SCOPE = "https://www.googleapis.com/auth/drive.file";
    static final String MS_AUTH_URL = "https://login.microsoftonline.com/common/oauth2/v2.0/authorize";
    static final String MS_TOKEN_URL = "https://login.microsoftonline.com/common/oauth2/v2.0/token";
    static final String MS_SCOPE = "offline_access User.Read Files.ReadWrite openid email";

    private static final long STATE_TTL_SECONDS = 600;
    private static final long EXPIRY_SLACK_SECONDS = 60;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final CloudStorageConnectionRepository connectionRepository;
    private final CloudExportTargetRepository targetRepository;
    private final TokenCipher tokenCipher;
    private final RestTemplate restTemplate;

    @Value("${auth.oauth.base-url:http://localhost:8080}")
    private String baseUrl;

    @Value("${auth.oauth.frontend-url:http://localhost:3000}")
    private String frontendUrl;

    @Value("${auth.oauth.google.client-id:}")
    private String googleClientId;

    @Value("${auth.oauth.google.client-secret:}")
    private String googleClientSecret;

    @Value("${auth.oauth.microsoft.client-id:}")
    private String microsoftClientId = "";

    @Value("${auth.oauth.microsoft.client-secret:}")
    private String microsoftClientSecret = "";

    @Value("${cloud.google.picker-api-key:}")
    private String googlePickerApiKey;

    @Value("${cloud.google.project-number:}")
    private String googleProjectNumber;

    private final String stateKeySeed;

    @org.springframework.beans.factory.annotation.Autowired
    public CloudConnectionService(
            CloudStorageConnectionRepository connectionRepository,
            CloudExportTargetRepository targetRepository,
            TokenCipher tokenCipher,
            @Value("${cloud.token-encryption-key:}") String stateKeySeed) {
        this(connectionRepository, targetRepository, tokenCipher, stateKeySeed, new RestTemplate());
    }

    CloudConnectionService(
            CloudStorageConnectionRepository connectionRepository,
            CloudExportTargetRepository targetRepository,
            TokenCipher tokenCipher,
            String stateKeySeed,
            RestTemplate restTemplate) {
        this.connectionRepository = connectionRepository;
        this.targetRepository = targetRepository;
        this.tokenCipher = tokenCipher;
        this.stateKeySeed = stateKeySeed;
        this.restTemplate = restTemplate;
    }

    // ── Connections listing ─────────────────────────────────────────────

    @Transactional(readOnly = true)
    public List<Map<String, Object>> listConnections(Users user) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (CloudProvider provider : CloudProvider.values()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("provider", provider.name());
            row.put("configured", isProviderConfigured(provider));
            connectionRepository.findByUserAndProvider(user, provider).ifPresentOrElse(conn -> {
                row.put("connected", true);
                row.put("accountEmail", conn.getAccountEmail());
                row.put("preferredForSlides", conn.isPreferredForSlides());
            }, () -> {
                row.put("connected", false);
                row.put("accountEmail", null);
                row.put("preferredForSlides", false);
            });
            out.add(row);
        }
        return out;
    }

    /** Marks which connected drive Play opens slides in; exactly one connection per user carries the flag. */
    @Transactional
    public void setSlidesProvider(Users user, CloudProvider provider) {
        CloudStorageConnection chosen = connectionRepository.findByUserAndProvider(user, provider)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "CLOUD_NOT_CONNECTED"));
        for (CloudStorageConnection conn : connectionRepository.findByUser(user)) {
            boolean wanted = conn == chosen || conn.getId() != null && conn.getId().equals(chosen.getId());
            if (conn.isPreferredForSlides() != wanted) {
                conn.setPreferredForSlides(wanted);
                connectionRepository.save(conn);
            }
        }
        if (!chosen.isPreferredForSlides()) {
            chosen.setPreferredForSlides(true);
            connectionRepository.save(chosen);
        }
    }

    public boolean isProviderConfigured(CloudProvider provider) {
        return switch (provider) {
            case GOOGLE_DRIVE -> !googleClientId.isBlank() && tokenCipher.isConfigured();
            case ONEDRIVE -> !microsoftClientId.isBlank() && tokenCipher.isConfigured();
        };
    }

    // ── returnTo validation ─────────────────────────────────────────────

    /** Accepts only relative in-app paths (must start with a single "/", no scheme, no
     * "//", no control characters, no spaces — those never belong in an in-app path). */
    public static String validateReturnTo(String returnTo) {
        if (returnTo == null || returnTo.isBlank()) {
            return "/dashboard/account";
        }
        boolean hasControlOrSpace = returnTo.chars()
                .anyMatch(c -> c <= 0x20 || Character.isWhitespace(c));
        if (!returnTo.startsWith("/") || returnTo.startsWith("//") || returnTo.contains("\\")
                || returnTo.contains(":") || hasControlOrSpace) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "returnTo must be a relative path");
        }
        return returnTo;
    }

    // ── OAuth state (signed, bound to user + expiry) ────────────────────

    public String buildConnectUrl(Users user, String returnTo) {
        return buildConnectUrl(user, returnTo, CloudProvider.GOOGLE_DRIVE);
    }

    public String buildConnectUrl(Users user, String returnTo, CloudProvider provider) {
        if (!isProviderConfigured(provider)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "CLOUD_NOT_CONFIGURED");
        }
        String state = signState(Map.of(
                "userId", user.getId(),
                "provider", provider.name(),
                "returnTo", returnTo,
                "exp", System.currentTimeMillis() / 1000 + STATE_TTL_SECONDS,
                "nonce", UUID.randomUUID().toString()));
        String redirectUri = callbackUri(provider);
        return switch (provider) {
            case GOOGLE_DRIVE -> "https://accounts.google.com/o/oauth2/v2/auth"
                    + "?client_id=" + urlEncode(googleClientId)
                    + "&redirect_uri=" + urlEncode(redirectUri)
                    + "&response_type=code"
                    + "&scope=" + urlEncode(DRIVE_FILE_SCOPE + " openid email")
                    + "&access_type=offline"
                    + "&prompt=consent"
                    + "&include_granted_scopes=true"
                    + "&state=" + urlEncode(state);
            case ONEDRIVE -> MS_AUTH_URL
                    + "?client_id=" + urlEncode(microsoftClientId)
                    + "&redirect_uri=" + urlEncode(redirectUri)
                    + "&response_type=code"
                    + "&response_mode=query"
                    + "&scope=" + urlEncode(MS_SCOPE)
                    + "&prompt=select_account"
                    + "&state=" + urlEncode(state);
        };
    }

    private String callbackUri(CloudProvider provider) {
        return baseUrl + "/cloud/v1/" + (provider == CloudProvider.ONEDRIVE ? "onedrive" : "google") + "/callback";
    }

    String signState(Map<String, Object> payload) {
        try {
            byte[] body = MAPPER.writeValueAsBytes(payload);
            String bodyB64 = Base64.getUrlEncoder().withoutPadding().encodeToString(body);
            return bodyB64 + "." + hmac(bodyB64);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to serialize OAuth state", e);
        }
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> verifyState(String state) {
        if (state == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Missing OAuth state");
        }
        int dot = state.lastIndexOf('.');
        if (dot <= 0 || dot == state.length() - 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid OAuth state");
        }
        String bodyB64 = state.substring(0, dot);
        String signature = state.substring(dot + 1);
        if (!MessageDigest.isEqual(signature.getBytes(StandardCharsets.UTF_8),
                hmac(bodyB64).getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid OAuth state");
        }
        Map<String, Object> payload;
        try {
            payload = MAPPER.readValue(Base64.getUrlDecoder().decode(bodyB64), Map.class);
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid OAuth state");
        }
        Object exp = payload.get("exp");
        if (!(exp instanceof Number n) || n.longValue() < System.currentTimeMillis() / 1000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Expired OAuth state");
        }
        return payload;
    }

    private String hmac(String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(stateKey(), "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException | java.security.InvalidKeyException e) {
            throw new IllegalStateException("Failed to sign OAuth state", e);
        }
    }

    private byte[] stateKey() {
        try {
            if (stateKeySeed == null || stateKeySeed.isBlank()) {
                throw new IllegalStateException("Cloud token encryption is not configured");
            }
            return MessageDigest.getInstance("SHA-256")
                    .digest(("cloud-state:" + stateKeySeed).getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    // ── Callback: exchange + upsert ─────────────────────────────────────

    @Transactional
    public void completeGoogleConnection(Users user, String code) {
        completeConnection(user, CloudProvider.GOOGLE_DRIVE, code);
    }

    @Transactional
    public void completeConnection(Users user, CloudProvider provider, String code) {
        MultiValueMap<String, String> body = new LinkedMultiValueMap<>();
        body.add("client_id", clientId(provider));
        body.add("client_secret", clientSecret(provider));
        body.add("code", code);
        body.add("grant_type", "authorization_code");
        body.add("redirect_uri", callbackUri(provider));
        if (provider == CloudProvider.ONEDRIVE) {
            body.add("scope", MS_SCOPE);
        }

        ResponseEntity<Map> response = restTemplate.postForEntity(tokenUrl(provider), body, Map.class);
        Map<String, Object> tokens = response.getBody();
        if (tokens == null || tokens.get("access_token") == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Token exchange failed");
        }
        upsertConnection(user, provider, tokens);
    }

    private static String tokenUrl(CloudProvider provider) {
        return provider == CloudProvider.ONEDRIVE ? MS_TOKEN_URL : GOOGLE_TOKEN_URL;
    }

    private String clientId(CloudProvider provider) {
        return provider == CloudProvider.ONEDRIVE ? microsoftClientId : googleClientId;
    }

    private String clientSecret(CloudProvider provider) {
        return provider == CloudProvider.ONEDRIVE ? microsoftClientSecret : googleClientSecret;
    }

    @SuppressWarnings("unchecked")
    void upsertConnection(Users user, CloudProvider provider, Map<String, Object> tokens) {
        CloudStorageConnection conn = connectionRepository.findByUserAndProvider(user, provider)
                .orElseGet(() -> {
                    CloudStorageConnection c = new CloudStorageConnection();
                    c.setUser(user);
                    c.setProvider(provider);
                    return c;
                });
        conn.setAccessTokenEnc(tokenCipher.encrypt((String) tokens.get("access_token")));
        // Google may omit refresh_token on re-consent — keep the stored one.
        String refreshToken = (String) tokens.get("refresh_token");
        if (refreshToken != null) {
            conn.setRefreshTokenEnc(tokenCipher.encrypt(refreshToken));
        }
        conn.setScope((String) tokens.get("scope"));
        Object expiresIn = tokens.get("expires_in");
        if (expiresIn instanceof Number n) {
            conn.setExpiresAt(LocalDateTime.now().plusSeconds(n.longValue()));
        }
        // Only overwrite the display email when this round actually yields one —
        // a token response without an id_token must never wipe a stored email.
        String accountEmail = accountEmailFromIdToken((String) tokens.get("id_token"));
        if (accountEmail != null && !accountEmail.isBlank()) {
            conn.setAccountEmail(accountEmail);
        }
        connectionRepository.save(conn);
    }

    private static String accountEmailFromIdToken(String idToken) {
        if (idToken == null) {
            return null;
        }
        try {
            String[] parts = idToken.split("\\.");
            if (parts.length < 2) {
                return null;
            }
            Map<String, Object> claims = MAPPER.readValue(
                    Base64.getUrlDecoder().decode(parts[1]), Map.class);
            Object email = claims.get("email");
            if (!(email instanceof String)) {
                email = claims.get("preferred_username");
            }
            return email instanceof String s ? s : null;
        } catch (IOException | IllegalArgumentException e) {
            return null;
        }
    }

    // ── Disconnect ──────────────────────────────────────────────────────

    @Transactional
    public void disconnect(Users user, CloudProvider provider) {
        connectionRepository.findByUserAndProvider(user, provider).ifPresent(conn -> {
            // Best-effort revoke; the row is removed either way and provider
            // errors must never leak to the client.
            if (provider == CloudProvider.GOOGLE_DRIVE) {
                try {
                    MultiValueMap<String, String> body = new LinkedMultiValueMap<>();
                    body.add("token", tokenCipher.decrypt(conn.getAccessTokenEnc()));
                    restTemplate.postForEntity(GOOGLE_REVOKE_URL, body, String.class);
                } catch (RuntimeException ignored) {
                    // ignore
                }
            }
            connectionRepository.delete(conn);
        });
        for (CloudExportTarget target : targetRepository.findByUserAndProvider(user, provider)) {
            targetRepository.delete(target);
        }
    }

    // ── Token access for delivery (Phase 4) and the Picker (Phase 5) ────

    public boolean isCloudConfigured() {
        return tokenCipher.isConfigured() && !googleClientId.isBlank();
    }

    // noRollbackFor: refreshAccessToken deletes a dead connection and then throws; without this
    // the ResponseStatusException would roll that delete back and the row would linger as "connected".
    @Transactional(noRollbackFor = ResponseStatusException.class)
    public String getValidAccessToken(Users user, CloudProvider provider) {
        CloudStorageConnection conn = connectionRepository.findByUserAndProvider(user, provider)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "CLOUD_NOT_CONNECTED"));
        if (conn.getExpiresAt() == null
                || conn.getExpiresAt().isAfter(LocalDateTime.now().plusSeconds(EXPIRY_SLACK_SECONDS))) {
            return tokenCipher.decrypt(conn.getAccessTokenEnc());
        }
        return refreshAccessToken(user, conn);
    }

    private String refreshAccessToken(Users user, CloudStorageConnection conn) {
        String refreshToken = conn.getRefreshTokenEnc() == null
                ? null : tokenCipher.decrypt(conn.getRefreshTokenEnc());
        if (refreshToken == null) {
            connectionRepository.delete(conn);
            throw new ResponseStatusException(HttpStatus.CONFLICT, "CLOUD_AUTH_EXPIRED");
        }
        MultiValueMap<String, String> body = new LinkedMultiValueMap<>();
        CloudProvider provider = conn.getProvider();
        body.add("client_id", clientId(provider));
        body.add("client_secret", clientSecret(provider));
        body.add("refresh_token", refreshToken);
        body.add("grant_type", "refresh_token");
        if (provider == CloudProvider.ONEDRIVE) {
            body.add("scope", MS_SCOPE);
        }

        try {
            ResponseEntity<Map> response = restTemplate.postForEntity(tokenUrl(provider), body, Map.class);
            Map<String, Object> tokens = response.getBody();
            if (tokens == null || tokens.get("access_token") == null) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "CLOUD_AUTH_EXPIRED");
            }
            upsertConnection(user, conn.getProvider(), tokens);
            return (String) tokens.get("access_token");
        } catch (ResponseStatusException e) {
            throw e;
        } catch (RuntimeException ex) {
            // invalid_grant (revoked/expired offline access) means the user must reconnect.
            String message = String.valueOf(ex.getMessage());
            if (message.contains("invalid_grant")) {
                connectionRepository.delete(conn);
                throw new ResponseStatusException(HttpStatus.CONFLICT, "CLOUD_AUTH_EXPIRED");
            }
            throw ex;
        }
    }

    // ── Google Picker config (the one deliberate token handout) ─────────

    public Map<String, Object> getPickerConfig(Users user) {
        if (googlePickerApiKey.isBlank() || googleProjectNumber.isBlank()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Google Picker is not configured");
        }
        return Map.of(
                "accessToken", getValidAccessToken(user, CloudProvider.GOOGLE_DRIVE),
                "apiKey", googlePickerApiKey,
                "projectNumber", googleProjectNumber);
    }

    public String redirectToFrontend(String returnTo, String queryParams) {
        return frontendUrl + returnTo + (returnTo.contains("?") ? "&" : "?") + queryParams;
    }

    private static String urlEncode(String value) {
        return java.net.URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
