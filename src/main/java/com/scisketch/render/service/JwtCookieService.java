package com.scisketch.render.service;

import com.scisketch.render.modal.AuthProvider;
import com.scisketch.render.modal.Users;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseCookie;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.List;

@Service
public class JwtCookieService {
    private final JwtEncoder jwtEncoder;

    @Value("${auth.jwt.ttl-hours:12}")
    private long ttlHours;

    @Value("${auth.cookie.secure:false}")
    private boolean secureCookie;

    @Value("${auth.cookie.same-site:Lax}")
    private String sameSite;

    public JwtCookieService(JwtEncoder jwtEncoder) {
        this.jwtEncoder = jwtEncoder;
    }

    public String createToken(Users user, Collection<AuthProvider> providers) {
        Instant now = Instant.now();
        List<String> providerNames = providers.stream()
                .map(Enum::name)
                .toList();

        JwtClaimsSet.Builder claimsBuilder = JwtClaimsSet.builder()
                .issuer("scisketch")
                .issuedAt(now)
                .expiresAt(now.plus(ttlHours, ChronoUnit.HOURS))
                .subject(user.getId())
                .claim("userId", user.getId())
                .claim("email", user.getEmail())
                .claim("displayName", user.getDisplayName())
                .claim("sessionVersion", user.getSessionVersion())
                .claim("providers", providerNames);

        // Workspace-picker context: which org this session currently acts as.
        // Refreshed here (login/signup) and by the workspace-switch endpoint;
        // read via CurrentOrgResolver, never trusted from anywhere but this claim.
        if (user.getLastActiveOrg() != null) {
            claimsBuilder.claim("activeOrgId", user.getLastActiveOrg().getId());
        }

        if (user.getProfileImageUrl() != null) {
            claimsBuilder.claim("avatarUrl", user.getProfileImageUrl());
        }

        JwtClaimsSet claims = claimsBuilder.build();

        return jwtEncoder.encode(JwtEncoderParameters.from(claims)).getTokenValue();
    }

    public ResponseCookie buildSessionCookie(String token) {
        return ResponseCookie.from("jwt_token", token)
                .httpOnly(true)
                .secure(secureCookie)
                .path("/")
                .sameSite(sameSite)
                .maxAge(Duration.ofHours(ttlHours))
                .build();
    }

    public ResponseCookie clearSessionCookie() {
        return ResponseCookie.from("jwt_token", "")
                .httpOnly(true)
                .secure(secureCookie)
                .path("/")
                .sameSite(sameSite)
                .maxAge(Duration.ZERO)
                .build();
    }
}
