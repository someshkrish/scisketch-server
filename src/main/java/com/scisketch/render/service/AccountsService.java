package com.scisketch.render.service;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

import com.scisketch.render.service.RepositoryService.OrganizationsRepositoryService;
import com.scisketch.render.service.RepositoryService.PasswordRepositoryService;
import com.scisketch.render.service.RepositoryService.UsersRepositoryService;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

@Service
public class AccountsService {
    private static final Logger LOGGER = Logger.getLogger(AccountsService.class.getName());
    private final PasswordEncoder passwordEncoder;
    private final OrganizationsRepositoryService orgService;
    private final PasswordRepositoryService passwordService;
    private final UsersRepositoryService userService;
    private final JwtEncoder jwtEncoder;

    public AccountsService(PasswordEncoder bCryptPasswordEncoder, OrganizationsRepositoryService orgService, PasswordRepositoryService passwordService, UsersRepositoryService userService, JwtEncoder jwtEncoder) {
        this.passwordEncoder = bCryptPasswordEncoder;
        this.orgService = orgService;
        this.passwordService = passwordService;
        this.userService = userService;
        this.jwtEncoder = jwtEncoder;
    }

    public String createAccount(Map<String, Object> signupParams) {
        String status = "OK";
        try {
            String userName = (String) signupParams.get("userName");
            String userMailId = (String) signupParams.get("emailId");
            String password = (String) signupParams.get("password");
            String encodedPassword = passwordEncoder.encode(password);
            String orgName = (String) signupParams.get("orgName");

            String orgId = orgService.addNewOrganization(orgName);
            String userId = userService.addNewUser(userName, userMailId, orgService.getOrganizationById(orgId));
            passwordService.addNewPassword(userId, encodedPassword);

            Instant now = Instant.now();
            JwtClaimsSet claims = JwtClaimsSet.builder()
                    .issuer("scisketch")
                    .issuedAt(now)
                    .expiresAt(now.plus(1, ChronoUnit.HOURS))
                    .subject(userName)
                    .claim("orgId", orgId)
                    .claim("userId", userId)
                    .claim("email", userMailId)
                    .build();

            String token = jwtEncoder.encode(JwtEncoderParameters.from(claims)).getTokenValue();

            return token;
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, "Exception while creating account: {0}", e.getMessage());
            status = "ERROR";
        }
        return status;
    }

    public String getAccountDetails(String id) {
        // Implementation for fetching account details
        return "{\"status\": \"OK\", \"data\": {\"id\": \"" + id + "\"}}";
    }
}
