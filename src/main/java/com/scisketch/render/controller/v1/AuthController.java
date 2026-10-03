package com.scisketch.render.controller.v1;

import com.scisketch.render.security.apitoken.TokenScope;
import com.scisketch.render.filter.access.GuestAccessible;
import com.scisketch.render.filter.access.PublicEndpoint;
import com.scisketch.render.service.AuthService;
import com.scisketch.render.service.JwtCookieService;
import com.scisketch.render.service.UserPreferenceService;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/auth/v1")
public class AuthController {
    private final AuthService authService;
    private final JwtCookieService jwtCookieService;
    private final UserPreferenceService userPreferenceService;

    @Value("${auth.oauth.base-url:http://localhost:8080}")
    private String baseUrl;

    @Value("${auth.oauth.frontend-url:http://localhost:5173}")
    private String frontendUrl;

    @Value("${auth.oauth.google.client-id:}")
    private String googleClientId;

    @Value("${auth.oauth.google.client-secret:}")
    private String googleClientSecret;

    @Value("${auth.oauth.microsoft.client-id:}")
    private String microsoftClientId;

    @Value("${auth.oauth.microsoft.client-secret:}")
    private String microsoftClientSecret;

    private final RestTemplate restTemplate = new RestTemplate();

    public AuthController(AuthService authService, JwtCookieService jwtCookieService,
            UserPreferenceService userPreferenceService) {
        this.authService = authService;
        this.jwtCookieService = jwtCookieService;
        this.userPreferenceService = userPreferenceService;
    }

    @PublicEndpoint
    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody LoginRequest request, HttpServletResponse response) {
        try {
            AuthService.AuthSession session = authService.login(request.emailId(), request.password());
            response.addHeader(HttpHeaders.SET_COOKIE, jwtCookieService.buildSessionCookie(session.token()).toString());
            return ResponseEntity.ok(Map.of(
                    "status", "OK",
                    "profile", session.profile()
            ));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", ex.getMessage()));
        }
    }

    @GuestAccessible
    @PostMapping("/logout")
    public ResponseEntity<?> logout(@AuthenticationPrincipal String userId, HttpServletResponse response) {
        if (userId != null && !userId.isBlank()) {
            authService.logout(userId);
        }
        response.addHeader(HttpHeaders.SET_COOKIE, jwtCookieService.clearSessionCookie().toString());
        return ResponseEntity.ok(Map.of("status", "OK"));
    }

    @TokenScope("profile:read")
    @GetMapping("/me")
    public ResponseEntity<?> me(@AuthenticationPrincipal String userId) {
        try {
            return ResponseEntity.ok(authService.getProfile(userId));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", ex.getMessage()));
        }
    }

    /** Account Settings' "Language" section -- see UserPreferenceService. `language` is
     * the small numeric code from {@link com.scisketch.render.modal.Language} (not a
     * BCP-47 string), read by the client on every page load (I18nContext.jsx) so a
     * signed-in user's language choice follows them across devices, not just this
     * browser's localStorage. Defaults to English (never a 404/null) when the user has
     * never set one, so the client never has to special-case "no preference yet". */
    @GetMapping("/preferences")
    public ResponseEntity<?> getPreferences(@AuthenticationPrincipal String userId) {
        return ResponseEntity.ok(Map.of("language", userPreferenceService.getLanguage(userId)));
    }

    @PostMapping("/preferences")
    public ResponseEntity<?> setPreferences(@AuthenticationPrincipal String userId, @RequestBody PreferencesRequest request) {
        try {
            userPreferenceService.setLanguage(userId, request.language());
            return ResponseEntity.ok(Map.of("status", "OK", "language", request.language()));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("error", ex.getMessage()));
        }
    }

    /** Account Settings' password section -- one endpoint for both "set a password" (an
     * OAuth-only account, `currentPassword` omitted) and "change password" (one already
     * set, `currentPassword` required and verified) -- see AuthService.setOrChangePassword. */
    @PostMapping("/password")
    public ResponseEntity<?> setOrChangePassword(
            @AuthenticationPrincipal String userId,
            @RequestBody PasswordRequest request,
            HttpServletResponse response) {
        try {
            AuthService.AuthSession session = authService.setOrChangePassword(
                    userId, request.currentPassword(), request.newPassword());
            response.addHeader(HttpHeaders.SET_COOKIE, jwtCookieService.buildSessionCookie(session.token()).toString());
            return ResponseEntity.ok(Map.of(
                    "status", "OK",
                    "profile", session.profile()
            ));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("error", ex.getMessage()));
        }
    }

    /** Account Settings' profile-photo upload -- see AuthService.uploadAvatar. No cookie
     * reissue: unlike a password change this isn't security-sensitive, so no session
     * invalidation is needed. */
    @PostMapping(value = "/avatar", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> uploadAvatar(
            @AuthenticationPrincipal String userId,
            @RequestParam("file") MultipartFile file) {
        try {
            AuthService.AuthProfile profile = authService.uploadAvatar(userId, file);
            return ResponseEntity.ok(Map.of(
                    "status", "OK",
                    "profile", profile
            ));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("error", ex.getMessage()));
        }
    }

    @PublicEndpoint
    @GetMapping("/providers")
    public Map<String, Object> providers() {
        Map<String, Object> providers = new LinkedHashMap<>();
        providers.put("manual", Map.of("enabled", true));
        providers.put("google", Map.of("enabled", isConfigured(googleClientId)));
        providers.put("microsoft", Map.of("enabled", isConfigured(microsoftClientId)));
        return Map.of("providers", providers);
    }

    @PublicEndpoint
    @GetMapping("/oauth/{provider}/start")
    public void startOauth(@PathVariable String provider, HttpServletResponse response) throws IOException {
        String redirectUri = baseUrl + "/auth/v1/oauth/" + provider.toLowerCase() + "/callback";
        String destination = switch (provider.toLowerCase()) {
            case "google" -> {
                if (!isConfigured(googleClientId)) yield null;
                yield "https://accounts.google.com/o/oauth2/v2/auth" +
                        "?client_id=" + URLEncoder.encode(googleClientId, StandardCharsets.UTF_8) +
                        "&redirect_uri=" + URLEncoder.encode(redirectUri, StandardCharsets.UTF_8) +
                        "&response_type=code" +
                        "&scope=" + URLEncoder.encode("openid email profile", StandardCharsets.UTF_8);
            }
            case "microsoft" -> {
                if (!isConfigured(microsoftClientId)) yield null;
                yield "https://login.microsoftonline.com/common/oauth2/v2.0/authorize" +
                        "?client_id=" + URLEncoder.encode(microsoftClientId, StandardCharsets.UTF_8) +
                        "&redirect_uri=" + URLEncoder.encode(redirectUri, StandardCharsets.UTF_8) +
                        "&response_type=code" +
                        "&scope=" + URLEncoder.encode("openid email profile", StandardCharsets.UTF_8);
            }
            default -> null;
        };

        if (destination == null) {
            response.sendRedirect(frontendUrl + "/login?oauth=" + provider + "&status=unconfigured");
            return;
        }

        response.sendRedirect(destination);
    }

    @PublicEndpoint
    @GetMapping("/oauth/google/callback")
    public void googleCallback(@RequestParam("code") String code, HttpServletResponse response) throws IOException {
        String tokenUri = "https://oauth2.googleapis.com/token";
        String redirectUri = baseUrl + "/auth/v1/oauth/google/callback";

        MultiValueMap<String, String> body = new LinkedMultiValueMap<>();
        body.add("client_id", googleClientId);
        body.add("client_secret", googleClientSecret);
        body.add("code", code);
        body.add("redirect_uri", redirectUri);
        body.add("grant_type", "authorization_code");

        try {
            Map tokenResponse = restTemplate.postForObject(tokenUri, body, Map.class);
            if (tokenResponse != null && tokenResponse.containsKey("access_token")) {
                String accessToken = (String) tokenResponse.get("access_token");

                // Get User Info
                HttpHeaders headers = new HttpHeaders();
                headers.setBearerAuth(accessToken);
                org.springframework.http.HttpEntity<?> entity = new org.springframework.http.HttpEntity<>(headers);
                ResponseEntity<Map> userInfoResponse = restTemplate.exchange(
                        "https://www.googleapis.com/oauth2/v2/userinfo",
                        org.springframework.http.HttpMethod.GET,
                        entity,
                        Map.class
                );

                if (userInfoResponse.getStatusCode().is2xxSuccessful() && userInfoResponse.getBody() != null) {
                    Map<String, Object> userInfo = userInfoResponse.getBody();
                    String email = (String) userInfo.get("email");
                    String id = (String) userInfo.get("id");
                    String name = (String) userInfo.get("name");
                    String picture = (String) userInfo.get("picture");

                    AuthService.AuthSession session = authService.providerLogin(
                            email, name, id, "GOOGLE", picture
                    );

                    response.addHeader(HttpHeaders.SET_COOKIE, jwtCookieService.buildSessionCookie(session.token()).toString());
                    response.sendRedirect(frontendUrl + "/dashboard");
                    return;
                }
            }
        } catch (Exception ex) {
            ex.printStackTrace();
        }
        
        response.sendRedirect(frontendUrl + "/login?status=error");
    }

    @PublicEndpoint
    @GetMapping("/oauth/microsoft/callback")
    public void microsoftCallback(@RequestParam("code") String code, HttpServletResponse response) throws IOException {
        String tokenUri = "https://login.microsoftonline.com/common/oauth2/v2.0/token";
        String redirectUri = baseUrl + "/auth/v1/oauth/microsoft/callback";

        MultiValueMap<String, String> body = new LinkedMultiValueMap<>();
        body.add("client_id", microsoftClientId);
        body.add("client_secret", microsoftClientSecret);
        body.add("code", code);
        body.add("redirect_uri", redirectUri);
        body.add("grant_type", "authorization_code");
        body.add("scope", "openid email profile");

        try {
            Map tokenResponse = restTemplate.postForObject(tokenUri, body, Map.class);
            // Read the user straight off the id_token's claims rather than calling Microsoft
            // Graph (/v1.0/me) for it -- Graph requires the access_token to carry a Graph-scoped
            // permission like User.Read, which "openid email profile" (pure OIDC scopes) does not
            // grant, so that call 403s regardless of the app registration's own permissions. The
            // id_token is already a signed JWT with exactly the claims we need (email/name), since
            // we requested the `email`/`profile` scopes -- no extra API call or Graph permission
            // needed at all. Not signature-verified here: this token arrived directly from
            // Microsoft over TLS via our own client-secret-authenticated request, the same trust
            // boundary the token exchange itself already relies on.
            if (tokenResponse != null && tokenResponse.containsKey("id_token")) {
                Map<String, Object> claims = decodeJwtClaimsUnverified((String) tokenResponse.get("id_token"));

                String email = (String) claims.get("email");
                if (email == null || email.isBlank()) {
                    // Falls back to the sign-in name for accounts with no verified `email`
                    // claim (some work/school tenants) -- a UPN is an email address in practice.
                    email = (String) claims.get("preferred_username");
                }
                String id = (String) claims.get("oid");
                if (id == null || id.isBlank()) {
                    id = (String) claims.get("sub");
                }
                String name = (String) claims.get("name");

                AuthService.AuthSession session = authService.providerLogin(
                        email, name, id, "MICROSOFT", null
                );

                response.addHeader(HttpHeaders.SET_COOKIE, jwtCookieService.buildSessionCookie(session.token()).toString());
                response.sendRedirect(frontendUrl + "/dashboard");
                return;
            }
        } catch (Exception ex) {
            ex.printStackTrace();
        }

        response.sendRedirect(frontendUrl + "/login?status=error");
    }

    private boolean isConfigured(String clientId) {
        return clientId != null && !clientId.isBlank();
    }

    /** Decodes a JWT's payload segment into its claims map without verifying the signature --
     * safe only because the caller (microsoftCallback) obtained this token directly from
     * Microsoft over a client-secret-authenticated HTTPS call, not from an untrusted client. */
    private Map<String, Object> decodeJwtClaimsUnverified(String jwt) {
        String[] parts = jwt.split("\\.");
        if (parts.length < 2) {
            throw new IllegalArgumentException("Malformed JWT: expected at least header.payload");
        }
        byte[] payloadBytes = java.util.Base64.getUrlDecoder().decode(parts[1]);
        try {
            return new com.fasterxml.jackson.databind.ObjectMapper().readValue(payloadBytes, Map.class);
        } catch (java.io.IOException e) {
            throw new IllegalArgumentException("Malformed JWT payload", e);
        }
    }

    public record LoginRequest(String emailId, String password) {
    }

    public record PasswordRequest(String currentPassword, String newPassword) {
    }

    public record PreferencesRequest(int language) {
    }
}
