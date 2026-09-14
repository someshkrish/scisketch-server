package com.scisketch.render.service;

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
import java.util.UUID;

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

    /**
     * `sessionVersion` is taken as an explicit param, not read off {@code user} --
     * it now lives in the separate {@code UserSessionState} table (split out of
     * Users, see that entity's doc), and this service has no business knowing
     * about that table. The caller (AuthService) is responsible for fetching
     * the current value; keeps this class a pure "mint a token from these
     * values" function.
     */
    public String createToken(Users user, int sessionVersion) {
        Instant now = Instant.now();

        // Payload kept deliberately minimal -- userId/email/sessionVersion/activeOrgId
        // are the only claims anything actually reads off the decoded token
        // (SecurityFilter); everything display-related (name, avatar, linked
        // providers) is served from the Users entity via AuthService.buildProfile
        // instead, never trusted from the JWT. No `sub` claim either -- it would
        // just duplicate `userId`, and nothing (no Spring JwtAuthenticationConverter,
        // no custom validator) reads the standard subject claim here; auth is all
        // manual in SecurityFilter, keyed off the `userId` claim.
        JwtClaimsSet.Builder claimsBuilder = JwtClaimsSet.builder()
                .issuer("scisketch")
                .issuedAt(now)
                .expiresAt(now.plus(ttlHours, ChronoUnit.HOURS))
                // Standard "jti" claim -- gives RevokedTokenService something to key a
                // per-token revocation row on (see its doc). Every token gets a fresh
                // one, including a re-issue for the same user/session (switch workspace).
                .id(UUID.randomUUID().toString())
                .claim("userId", user.getId())
                .claim("email", user.getEmail())
                .claim("sessionVersion", sessionVersion);

        // Workspace-picker context: which org this session currently acts as.
        // Refreshed here (login/signup) and by the workspace-switch endpoint;
        // read via CurrentOrgResolver, never trusted from anywhere but this claim.
        if (user.getLastActiveOrg() != null) {
            claimsBuilder.claim("activeOrgId", user.getLastActiveOrg().getId());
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
