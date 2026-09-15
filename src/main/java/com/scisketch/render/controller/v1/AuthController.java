package com.scisketch.render.controller.v1;

import com.scisketch.render.filter.access.GuestAccessible;
import com.scisketch.render.filter.access.PublicEndpoint;
import com.scisketch.render.service.AuthService;
import com.scisketch.render.service.JwtCookieService;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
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

    public AuthController(AuthService authService, JwtCookieService jwtCookieService) {
        this.authService = authService;
        this.jwtCookieService = jwtCookieService;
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

    @GetMapping("/me")
    public ResponseEntity<?> me(@AuthenticationPrincipal String userId) {
        try {
            return ResponseEntity.ok(authService.getProfile(userId));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", ex.getMessage()));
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

    private boolean isConfigured(String clientId) {
        return clientId != null && !clientId.isBlank();
    }

    public record LoginRequest(String emailId, String password) {
    }
}
