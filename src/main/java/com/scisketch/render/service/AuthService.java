package com.scisketch.render.service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

import com.scisketch.render.modal.Organizations;
import com.scisketch.render.modal.Users;
import com.scisketch.render.service.RepositoryService.OrganizationsRepositoryService;
import com.scisketch.render.service.RepositoryService.PasswordRepositoryService;
import com.scisketch.render.service.RepositoryService.UsersRepositoryService;

@Service
public class AuthService {
    private static final Logger LOGGER = Logger.getLogger(AuthService.class.getName());
    
    private final PasswordEncoder passwordEncoder;
    private final OrganizationsRepositoryService orgService;
    private final PasswordRepositoryService passwordService;
    private final UsersRepositoryService userService;
    private final JwtEncoder jwtEncoder;

    public AuthService(PasswordEncoder bCryptPasswordEncoder, OrganizationsRepositoryService orgService, PasswordRepositoryService passwordService, UsersRepositoryService userService, JwtEncoder jwtEncoder) {
        this.passwordEncoder = bCryptPasswordEncoder;
        this.orgService = orgService;
        this.passwordService = passwordService;
        this.userService = userService;
        this.jwtEncoder = jwtEncoder;
    }

    public ResponseEntity<?> login(Map<String, Object> loginParams) {
        try {
        String emailId = (String) loginParams.get("emailId");
        String password = (String) loginParams.get("password");

        // Fetch user
        Users user = userService.getUserByEmail(emailId);
        if (user == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "Invalid email or password"));
        }

        // Validate password
        String storedEncodedPassword = passwordService.getPasswordByUserId(user.getId());
        if (!passwordEncoder.matches(password, storedEncodedPassword)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "Invalid email or password"));
        }

        // Fetch org details
        Organizations org = orgService.getOrganizationById(user.getOrgId().getOrgId());

        // Generate JWT
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer("https://auth.scisketch.com")
                .issuedAt(now)
                .expiresAt(now.plus(1, ChronoUnit.HOURS))
                .subject(user.getUserName())
                .claim("orgId", org.getOrgId())
                .claim("userId", user.getId())
                .claim("email", emailId)
                .build();

        String token = jwtEncoder.encode(JwtEncoderParameters.from(claims)).getTokenValue();

        // Return success
        return ResponseEntity.ok(Map.of(
                "message", "Login successful",
                "token", token
        ));

    } catch (Exception e) {
        LOGGER.log(Level.SEVERE, "Exception during login: {0}", e.getMessage());
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(Map.of("error", "Internal server error"));
    }
    }   
}
