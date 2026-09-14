package com.scisketch.render.service;

import org.springframework.stereotype.Service;

@Service
public class AccountsService {
    private final AuthService authService;

    public AccountsService(AuthService authService) {
        this.authService = authService;
    }

    public AuthService.AuthSession createAccount(String displayName, String email, String password) {
        return authService.registerManualAccount(displayName, email, password);
    }

    public AuthService.AuthProfile getAccountDetails(String id) {
        return authService.getProfile(id);
    }

    public AuthService.AuthSession switchWorkspace(String userId, String orgId) {
        return authService.switchActiveOrg(userId, orgId);
    }
}
