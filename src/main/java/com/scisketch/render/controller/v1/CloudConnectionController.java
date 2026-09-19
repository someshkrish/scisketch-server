package com.scisketch.render.controller.v1;

import com.scisketch.render.modal.CloudProvider;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.UsersRepository;
import com.scisketch.render.service.CloudConnectionService;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.Map;

/**
 * Cloud storage connections (Google Drive now, OneDrive in Phase 6). Every route is
 * authenticated (no @PublicEndpoint — the callback authenticates via the signed state
 * against the session user). Scope of every query is the authenticated user (IDOR rule).
 */
@RestController
@RequestMapping("/cloud/v1")
public class CloudConnectionController {
    private final CloudConnectionService cloudConnectionService;
    private final UsersRepository usersRepository;

    public CloudConnectionController(CloudConnectionService cloudConnectionService,
                                     UsersRepository usersRepository) {
        this.cloudConnectionService = cloudConnectionService;
        this.usersRepository = usersRepository;
    }

    @GetMapping("/connections")
    public Object connections(@AuthenticationPrincipal String userId) {
        return cloudConnectionService.listConnections(resolveUser(userId));
    }

    @GetMapping("/google/connect")
    public void googleConnect(@AuthenticationPrincipal String userId,
                              @RequestParam(value = "returnTo", required = false) String returnTo,
                              HttpServletResponse response) throws IOException {
        Users user = resolveUser(userId);
        String safeReturnTo = CloudConnectionService.validateReturnTo(returnTo);
        response.sendRedirect(cloudConnectionService.buildConnectUrl(user, safeReturnTo));
    }

    /**
     * Verified against the signed state (CSRF) and the session user. On any failure we
     * redirect with ?cloud=error — never the provider's response body or any token.
     */
    @GetMapping("/google/callback")
    public void googleCallback(@AuthenticationPrincipal String userId,
                               @RequestParam(value = "code", required = false) String code,
                               @RequestParam(value = "state", required = false) String state,
                               HttpServletResponse response) throws IOException {
        Users user = resolveUser(userId);
        String returnTo;
        try {
            Map<String, Object> claims = cloudConnectionService.verifyState(state);
            if (!user.getId().equals(claims.get("userId"))) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "State user mismatch");
            }
            returnTo = CloudConnectionService.validateReturnTo((String) claims.get("returnTo"));
            cloudConnectionService.completeGoogleConnection(user, code);
        } catch (RuntimeException ex) {
            response.sendRedirect(cloudConnectionService.redirectToFrontend(
                    "/dashboard/account", "cloud=error&provider=google"));
            return;
        }
        response.sendRedirect(cloudConnectionService.redirectToFrontend(
                returnTo, "cloud=connected&provider=google"));
    }

    @DeleteMapping("/connections/{provider}")
    public Object disconnect(@AuthenticationPrincipal String userId,
                             @PathVariable String provider) {
        Users user = resolveUser(userId);
        cloudConnectionService.disconnect(user, parseProvider(provider));
        return Map.of("status", "OK");
    }

    /**
     * The single deliberate exception to "the client never holds provider tokens": the
     * Google Picker is a Google-hosted widget that can only authenticate in the browser,
     * so it needs the short-lived access token. It expires in ~1h, is scoped to
     * drive.file only, and the refresh token never leaves the server.
     */
    @GetMapping("/google/picker-config")
    public Object pickerConfig(@AuthenticationPrincipal String userId) {
        return cloudConnectionService.getPickerConfig(resolveUser(userId));
    }

    private Users resolveUser(String userId) {
        return usersRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User not found"));
    }

    static CloudProvider parseProvider(String provider) {
        try {
            return CloudProvider.valueOf(provider.toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown provider");
        }
    }
}
