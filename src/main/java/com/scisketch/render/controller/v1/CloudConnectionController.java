package com.scisketch.render.controller.v1;

import com.scisketch.render.modal.CloudProvider;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.UsersRepository;
import com.scisketch.render.service.CloudConnectionService;
import com.scisketch.render.service.CloudFolderService;
import com.scisketch.render.service.CloudRequestException;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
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
    private final CloudFolderService cloudFolderService;

    public CloudConnectionController(CloudConnectionService cloudConnectionService,
                                     UsersRepository usersRepository,
                                     CloudFolderService cloudFolderService) {
        this.cloudConnectionService = cloudConnectionService;
        this.usersRepository = usersRepository;
        this.cloudFolderService = cloudFolderService;
    }

    @GetMapping("/connections")
    public Object connections(@AuthenticationPrincipal String userId) {
        return cloudConnectionService.listConnections(resolveUser(userId));
    }

    @GetMapping("/google/connect")
    public void googleConnect(@AuthenticationPrincipal String userId,
                              @RequestParam(value = "returnTo", required = false) String returnTo,
                              HttpServletResponse response) throws IOException {
        connect(userId, returnTo, CloudProvider.GOOGLE_DRIVE, response);
    }

    @GetMapping("/onedrive/connect")
    public void onedriveConnect(@AuthenticationPrincipal String userId,
                                @RequestParam(value = "returnTo", required = false) String returnTo,
                                HttpServletResponse response) throws IOException {
        connect(userId, returnTo, CloudProvider.ONEDRIVE, response);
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
        callback(userId, code, state, CloudProvider.GOOGLE_DRIVE, "google", response);
    }

    @GetMapping("/onedrive/callback")
    public void onedriveCallback(@AuthenticationPrincipal String userId,
                                 @RequestParam(value = "code", required = false) String code,
                                 @RequestParam(value = "state", required = false) String state,
                                 HttpServletResponse response) throws IOException {
        callback(userId, code, state, CloudProvider.ONEDRIVE, "onedrive", response);
    }

    private void connect(String userId, String returnTo, CloudProvider provider,
                         HttpServletResponse response) throws IOException {
        Users user = resolveUser(userId);
        String safeReturnTo = CloudConnectionService.validateReturnTo(returnTo);
        response.sendRedirect(cloudConnectionService.buildConnectUrl(user, safeReturnTo, provider));
    }

    private void callback(String userId, String code, String state, CloudProvider provider, String routeName,
                          HttpServletResponse response) throws IOException {
        Users user = resolveUser(userId);
        String returnTo;
        try {
            Map<String, Object> claims = cloudConnectionService.verifyState(state);
            if (!user.getId().equals(claims.get("userId"))
                    || (claims.get("provider") != null && !provider.name().equals(claims.get("provider")))) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "State mismatch");
            }
            returnTo = CloudConnectionService.validateReturnTo((String) claims.get("returnTo"));
            cloudConnectionService.completeConnection(user, provider, code);
        } catch (RuntimeException ex) {
            response.sendRedirect(cloudConnectionService.redirectToFrontend(
                    "/dashboard/account", "cloud=error&provider=" + routeName));
            return;
        }
        response.sendRedirect(cloudConnectionService.redirectToFrontend(
                returnTo, "cloud=connected&provider=" + routeName));
    }

    @DeleteMapping("/connections/{provider}")
    public Object disconnect(@AuthenticationPrincipal String userId,
                             @PathVariable String provider) {
        Users user = resolveUser(userId);
        cloudConnectionService.disconnect(user, parseProvider(provider));
        return Map.of("status", "OK");
    }

    /** OneDrive has no browser-side picker: the client browses folders through this proxy. */
    @GetMapping("/onedrive/folders")
    public ResponseEntity<?> onedriveFolders(@AuthenticationPrincipal String userId,
                                             @RequestParam(value = "parentId", required = false) String parentId) {
        Users user = resolveUser(userId);
        try {
            return ResponseEntity.ok(cloudFolderService.list(user, CloudProvider.ONEDRIVE, parentId));
        } catch (CloudRequestException e) {
            return ResponseEntity.status(e.getStatus()).body(Map.of("code", e.getCode(), "error", e.getMessage()));
        }
    }

    @PostMapping("/google/folders")
    public ResponseEntity<?> googleCreateFolder(@AuthenticationPrincipal String userId,
                                                @RequestBody Map<String, Object> body) {
        return createFolder(userId, CloudProvider.GOOGLE_DRIVE, body);
    }

    @PostMapping("/onedrive/folders")
    public ResponseEntity<?> onedriveCreateFolder(@AuthenticationPrincipal String userId,
                                                  @RequestBody Map<String, Object> body) {
        return createFolder(userId, CloudProvider.ONEDRIVE, body);
    }

    private ResponseEntity<?> createFolder(String userId, CloudProvider provider, Map<String, Object> body) {
        Users user = resolveUser(userId);
        try {
            return ResponseEntity.ok(cloudFolderService.create(user, provider,
                    body.get("parentId") instanceof String p ? p : null,
                    body.get("name") instanceof String n ? n : null));
        } catch (CloudRequestException e) {
            return ResponseEntity.status(e.getStatus()).body(Map.of("code", e.getCode(), "error", e.getMessage()));
        }
    }

    /** Which connected drive Play opens slides in (Account settings). */
    @PutMapping("/preferences/slides-provider")
    public ResponseEntity<?> setSlidesProvider(@AuthenticationPrincipal String userId,
                                               @RequestBody Map<String, Object> body) {
        Users user = resolveUser(userId);
        CloudProvider provider;
        try {
            provider = CloudProvider.valueOf(String.valueOf(body.get("provider")).toUpperCase());
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("code", "CLOUD_DESTINATION_INVALID", "error", "Unknown provider"));
        }
        try {
            cloudConnectionService.setSlidesProvider(user, provider);
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode()).body(Map.of("code", String.valueOf(e.getReason()), "error", "Connect this cloud account first"));
        }
        return ResponseEntity.ok(Map.of("status", "OK", "provider", provider.name()));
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
