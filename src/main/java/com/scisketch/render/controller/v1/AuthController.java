package com.scisketch.render.controller.v1;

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

import java.io.IOException;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/auth/v1")
public class AuthController {
    private final AuthService authService;
    private final JwtCookieService jwtCookieService;

    @Value("${auth.oauth.google.url:}")
    private String googleOauthUrl;

    @Value("${auth.oauth.microsoft.url:}")
    private String microsoftOauthUrl;

    @Value("${auth.oauth.zoho.url:}")
    private String zohoOauthUrl;

    public AuthController(AuthService authService, JwtCookieService jwtCookieService) {
        this.authService = authService;
        this.jwtCookieService = jwtCookieService;
    }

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

    @GetMapping("/providers")
    public Map<String, Object> providers() {
        Map<String, Object> providers = new LinkedHashMap<>();
        providers.put("manual", Map.of("enabled", true));
        providers.put("google", Map.of("enabled", isConfigured(googleOauthUrl)));
        providers.put("microsoft", Map.of("enabled", isConfigured(microsoftOauthUrl)));
        providers.put("zoho", Map.of("enabled", isConfigured(zohoOauthUrl)));
        return Map.of("providers", providers);
    }

    @GetMapping("/oauth/{provider}/start")
    public void startOauth(@PathVariable String provider, HttpServletResponse response) throws IOException {
        String destination = switch (provider.toLowerCase()) {
            case "google" -> googleOauthUrl;
            case "microsoft" -> microsoftOauthUrl;
            case "zoho" -> zohoOauthUrl;
            default -> null;
        };

        if (!isConfigured(destination)) {
            response.sendRedirect("/login?oauth=" + provider + "&status=unconfigured");
            return;
        }

        response.sendRedirect(destination);
    }

    private boolean isConfigured(String url) {
        return url != null && !url.isBlank() && URI.create(url).getScheme() != null;
    }

    public record LoginRequest(String emailId, String password) {
    }
}
