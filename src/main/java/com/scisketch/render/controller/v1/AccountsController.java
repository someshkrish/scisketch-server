package com.scisketch.render.controller.v1;

import com.scisketch.render.filter.access.PublicEndpoint;
import com.scisketch.render.service.AccountsService;
import com.scisketch.render.service.AuthService;
import com.scisketch.render.service.JwtCookieService;
import jakarta.servlet.http.HttpServletResponse;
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

import java.util.Map;

@RestController
@RequestMapping("/accounts/v1")
public class AccountsController {
    private final AccountsService accountsService;
    private final JwtCookieService jwtCookieService;

    public AccountsController(AccountsService accountsService, JwtCookieService jwtCookieService) {
        this.accountsService = accountsService;
        this.jwtCookieService = jwtCookieService;
    }

    @PublicEndpoint
    @PostMapping("/create")
    public ResponseEntity<?> createAccount(@RequestBody CreateAccountRequest request, HttpServletResponse response) {
        try {
            AuthService.AuthSession session = accountsService.createAccount(
                    request.userName(),
                    request.emailId(),
                    request.password()
            );
            response.addHeader(HttpHeaders.SET_COOKIE, jwtCookieService.buildSessionCookie(session.token()).toString());
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                    "status", "OK",
                    "profile", session.profile()
            ));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("error", ex.getMessage()));
        }
    }

    @GetMapping("/details/{id}")
    public ResponseEntity<?> getAccountDetails(@PathVariable String id, @AuthenticationPrincipal String userId) {
        if (userId == null || !userId.equals(id)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("error", "Forbidden"));
        }
        return ResponseEntity.ok(accountsService.getAccountDetails(id));
    }

    /**
     * Workspace picker's switch action (see DOCUMENTATION.md §11). Greenfield —
     * no client wiring exists yet, built so it's ready when the picker's
     * "Continue" button is wired to call it.
     */
    @PostMapping("/workspace/{orgId}")
    public ResponseEntity<?> switchWorkspace(
            @AuthenticationPrincipal String userId,
            @PathVariable String orgId,
            HttpServletResponse response) {
        try {
            AuthService.AuthSession session = accountsService.switchWorkspace(userId, orgId);
            response.addHeader(HttpHeaders.SET_COOKIE, jwtCookieService.buildSessionCookie(session.token()).toString());
            return ResponseEntity.ok(Map.of(
                    "status", "OK",
                    "profile", session.profile()
            ));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("error", ex.getMessage()));
        }
    }

    public record CreateAccountRequest(String userName, String emailId, String password) {
    }
}
