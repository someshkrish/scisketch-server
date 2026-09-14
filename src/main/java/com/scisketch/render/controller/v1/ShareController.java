package com.scisketch.render.controller.v1;

import com.scisketch.render.access.AccessControlService;
import com.scisketch.render.access.ResourceType;
import com.scisketch.render.access.ShareLinkResolution;
import com.scisketch.render.modal.FolderShare;
import com.scisketch.render.modal.Organization;
import com.scisketch.render.modal.ResourceShareLink;
import com.scisketch.render.modal.SharePermission;
import com.scisketch.render.modal.SketchShare;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.UsersRepository;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Sharing endpoints for folders and sketches — thin controllers over
 * {@link AccessControlService}, which owns every rule (permission ceiling,
 * folder inheritance, cascading revocation). See that class's docstring for
 * the design rationale.
 *
 * <p>Creating a share needs no separate controller-level access check: the
 * owner-bypass-or-ceiling logic inside {@code AccessControlService.grant*}
 * already fully authorizes the request on its own (404 for a nonexistent
 * resource, 403 if the caller can't grant that specific permission) —
 * <b>an earlier version of this controller additionally required EDIT access
 * just to create any share at all, which silently overrode the ceiling's own,
 * more nuanced rule and made it impossible for a VIEW holder to ever re-share
 * at VIEW, contradicting the design. Found via an end-to-end check, not a
 * unit test — the unit tests called the service directly and never exercised
 * this controller-level gate.</b> Revoke/downgrade require owner-or-EDIT
 * access on the resource ({@code AccessControlService.requireCanManageShare}).
 * Granting to an org is restricted to orgs the granter actually belongs to,
 * and granting to a person outside the granter's active org is gated by that
 * org's {@code allowExternalSharing} flag — both enforced in
 * {@code AccessControlService.assertSharingAllowed} (see DOCUMENTATION.md
 * §11 and FILE_FOLDER_SHARING_DESIGN.md).</p>
 */
@RestController
@RequestMapping("/sketch/v1")
public class ShareController {

    private final AccessControlService accessControlService;
    private final UsersRepository usersRepository;

    public ShareController(AccessControlService accessControlService, UsersRepository usersRepository) {
        this.accessControlService = accessControlService;
        this.usersRepository = usersRepository;
    }

    @GetMapping("/folders/{id}/shares")
    public ResponseEntity<?> listFolderShares(@AuthenticationPrincipal String userId, @PathVariable String id) {
        try {
            List<Map<String, Object>> dtos = accessControlService.listFolderShares(id, userId).stream()
                    .map(s -> shareDto(s.getId(), s.getPermission(), s.getSharedWithUser(), s.getSharedWithOrg(), s.getCreatedAt().toString()))
                    .toList();
            return ResponseEntity.ok(dtos);
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode())
                    .body(Map.of("error", e.getReason() != null ? e.getReason() : "Request failed"));
        }
    }

    @PostMapping("/folders/{id}/shares")
    public ResponseEntity<?> shareFolder(
            @AuthenticationPrincipal String userId,
            @PathVariable String id,
            @RequestBody ShareRequest request) {
        try {
            SharePermission permission = parsePermission(request.getPermission());
            String granteeUserId = resolveGranteeUserId(request);
            FolderShare share = accessControlService.grantFolderAccess(
                    id, userId, granteeUserId, request.getOrgId(), permission);
            return ResponseEntity.ok(Map.of("id", share.getId(), "permission", share.getPermission().name()));
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode())
                    .body(Map.of("error", e.getReason() != null ? e.getReason() : "Request failed"));
        }
    }

    @DeleteMapping("/folders/shares/{shareId}")
    public ResponseEntity<?> revokeFolderShare(
            @AuthenticationPrincipal String userId,
            @PathVariable String shareId,
            @RequestParam(defaultValue = "false") boolean cascade) {
        try {
            accessControlService.revokeFolderShare(shareId, userId, cascade);
            return ResponseEntity.ok(Map.of("success", true));
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode())
                    .body(Map.of("error", e.getReason() != null ? e.getReason() : "Request failed"));
        }
    }

    @PatchMapping("/folders/shares/{shareId}")
    public ResponseEntity<?> downgradeFolderShare(
            @AuthenticationPrincipal String userId,
            @PathVariable String shareId,
            @RequestBody(required = false) DowngradeRequest request,
            @RequestParam(defaultValue = "false") boolean cascade) {
        try {
            SharePermission permission = parsePermission(request != null ? request.getPermission() : null);
            accessControlService.downgradeFolderShare(shareId, permission, userId, cascade);
            return ResponseEntity.ok(Map.of("success", true));
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode())
                    .body(Map.of("error", e.getReason() != null ? e.getReason() : "Request failed"));
        }
    }

    @GetMapping("/{id}/shares")
    public ResponseEntity<?> listSketchShares(@AuthenticationPrincipal String userId, @PathVariable String id) {
        try {
            List<Map<String, Object>> dtos = accessControlService.listSketchShares(id, userId).stream()
                    .map(s -> shareDto(s.getId(), s.getPermission(), s.getSharedWithUser(), s.getSharedWithOrg(), s.getCreatedAt().toString()))
                    .toList();
            return ResponseEntity.ok(dtos);
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode())
                    .body(Map.of("error", e.getReason() != null ? e.getReason() : "Request failed"));
        }
    }

    @PostMapping("/{id}/shares")
    public ResponseEntity<?> shareSketch(
            @AuthenticationPrincipal String userId,
            @PathVariable String id,
            @RequestBody ShareRequest request) {
        try {
            SharePermission permission = parsePermission(request.getPermission());
            String granteeUserId = resolveGranteeUserId(request);
            SketchShare share = accessControlService.grantSketchAccess(
                    id, userId, granteeUserId, request.getOrgId(), permission);
            return ResponseEntity.ok(Map.of("id", share.getId(), "permission", share.getPermission().name()));
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode())
                    .body(Map.of("error", e.getReason() != null ? e.getReason() : "Request failed"));
        }
    }

    @DeleteMapping("/shares/{shareId}")
    public ResponseEntity<?> revokeSketchShare(
            @AuthenticationPrincipal String userId,
            @PathVariable String shareId,
            @RequestParam(defaultValue = "false") boolean cascade) {
        try {
            accessControlService.revokeSketchShare(shareId, userId, cascade);
            return ResponseEntity.ok(Map.of("success", true));
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode())
                    .body(Map.of("error", e.getReason() != null ? e.getReason() : "Request failed"));
        }
    }

    @PatchMapping("/shares/{shareId}")
    public ResponseEntity<?> downgradeSketchShare(
            @AuthenticationPrincipal String userId,
            @PathVariable String shareId,
            @RequestBody(required = false) DowngradeRequest request,
            @RequestParam(defaultValue = "false") boolean cascade) {
        try {
            SharePermission permission = parsePermission(request != null ? request.getPermission() : null);
            accessControlService.downgradeSketchShare(shareId, permission, userId, cascade);
            return ResponseEntity.ok(Map.of("success", true));
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode())
                    .body(Map.of("error", e.getReason() != null ? e.getReason() : "Request failed"));
        }
    }

    // ---- Share links ("General access") -- see SHARING_LINKS_DESIGN.md ------

    @GetMapping("/folders/{id}/share-link")
    public ResponseEntity<?> getFolderShareLink(@AuthenticationPrincipal String userId, @PathVariable String id) {
        return getShareLink(ResourceType.FOLDER, id, userId);
    }

    @PutMapping("/folders/{id}/share-link")
    public ResponseEntity<?> putFolderShareLink(@AuthenticationPrincipal String userId, @PathVariable String id,
            @RequestBody ShareLinkRequest request) {
        return putShareLink(ResourceType.FOLDER, id, userId, request);
    }

    @DeleteMapping("/folders/{id}/share-link")
    public ResponseEntity<?> deleteFolderShareLink(@AuthenticationPrincipal String userId, @PathVariable String id) {
        return deleteShareLink(ResourceType.FOLDER, id, userId);
    }

    @GetMapping("/{id}/share-link")
    public ResponseEntity<?> getSketchShareLink(@AuthenticationPrincipal String userId, @PathVariable String id) {
        return getShareLink(ResourceType.SKETCH, id, userId);
    }

    @PutMapping("/{id}/share-link")
    public ResponseEntity<?> putSketchShareLink(@AuthenticationPrincipal String userId, @PathVariable String id,
            @RequestBody ShareLinkRequest request) {
        return putShareLink(ResourceType.SKETCH, id, userId, request);
    }

    @DeleteMapping("/{id}/share-link")
    public ResponseEntity<?> deleteSketchShareLink(@AuthenticationPrincipal String userId, @PathVariable String id) {
        return deleteShareLink(ResourceType.SKETCH, id, userId);
    }

    /** Redeems a link token -- no resourceType/id in the path since the token alone
     * carries that. Requires the caller to be logged in (this app has no anonymous
     * browsing), same as every other endpoint under /sketch/v1. */
    @PostMapping("/share-links/resolve/{token}")
    public ResponseEntity<?> resolveShareLink(@AuthenticationPrincipal String userId, @PathVariable String token) {
        try {
            ShareLinkResolution resolution = accessControlService.resolveShareLink(token, userId);
            return ResponseEntity.ok(Map.of(
                    "resourceType", resolution.resourceType().name(),
                    "resourceId", resolution.resourceId(),
                    "permission", resolution.permission().name()));
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode())
                    .body(Map.of("error", e.getReason() != null ? e.getReason() : "Request failed"));
        }
    }

    private ResponseEntity<?> getShareLink(ResourceType type, String resourceId, String userId) {
        try {
            ResourceShareLink link = accessControlService.getActiveShareLink(type, resourceId, userId);
            return ResponseEntity.ok(link == null ? null : shareLinkDto(link));
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode())
                    .body(Map.of("error", e.getReason() != null ? e.getReason() : "Request failed"));
        }
    }

    private ResponseEntity<?> putShareLink(ResourceType type, String resourceId, String userId, ShareLinkRequest request) {
        try {
            SharePermission permission = parsePermission(request.getPermission());
            ResourceShareLink link = accessControlService.createShareLink(
                    type, resourceId, userId, permission, request.getRestrictToOrgId());
            return ResponseEntity.ok(shareLinkDto(link));
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode())
                    .body(Map.of("error", e.getReason() != null ? e.getReason() : "Request failed"));
        }
    }

    private ResponseEntity<?> deleteShareLink(ResourceType type, String resourceId, String userId) {
        try {
            accessControlService.revokeShareLink(type, resourceId, userId);
            return ResponseEntity.ok(Map.of("success", true));
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode())
                    .body(Map.of("error", e.getReason() != null ? e.getReason() : "Request failed"));
        }
    }

    private Map<String, Object> shareLinkDto(ResourceShareLink link) {
        Map<String, Object> dto = new HashMap<>();
        dto.put("token", link.getToken());
        dto.put("permission", link.getPermission().name());
        dto.put("createdAt", link.getCreatedAt().toString());
        Organization restrictedToOrg = link.getRestrictedToOrg();
        if (restrictedToOrg != null) {
            dto.put("restrictedToOrg", Map.of("id", restrictedToOrg.getId(), "name", restrictedToOrg.getName()));
        }
        return dto;
    }

    private static SharePermission parsePermission(String raw) {
        try {
            return SharePermission.valueOf((raw == null ? "" : raw).trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "permission must be VIEW or EDIT");
        }
    }

    /** {@code userId} (picked from the org-member search) and {@code email}
     * (typed for someone outside the org) are two ways to name the same kind
     * of target -- resolved to a single userId here, once, so
     * AccessControlService only ever has to deal with one shape. An email that
     * doesn't match any account is a 404: sharing with someone not yet on
     * SciSketch isn't supported yet (see FILE_FOLDER_SHARING_DESIGN.md's open
     * items) rather than silently doing nothing. */
    private String resolveGranteeUserId(ShareRequest request) {
        if (request.getUserId() != null) {
            return request.getUserId();
        }
        if (request.getEmail() != null && !request.getEmail().isBlank()) {
            Users user = usersRepository.findByEmailIgnoreCase(request.getEmail().trim())
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                            "No SciSketch account found for that email"));
            return user.getId();
        }
        return null;
    }

    private Map<String, Object> shareDto(String id, SharePermission permission, Users sharedWithUser,
            Organization sharedWithOrg, String createdAt) {
        Map<String, Object> dto = new HashMap<>();
        dto.put("id", id);
        dto.put("permission", permission.name());
        dto.put("createdAt", createdAt);
        if (sharedWithUser != null) {
            Map<String, Object> user = new HashMap<>();
            user.put("id", sharedWithUser.getId());
            user.put("name", sharedWithUser.getDisplayName());
            user.put("email", sharedWithUser.getEmail());
            dto.put("user", user);
        } else {
            Map<String, Object> org = new HashMap<>();
            org.put("id", sharedWithOrg.getId());
            org.put("name", sharedWithOrg.getName());
            dto.put("org", org);
        }
        return dto;
    }

    public static class ShareRequest {
        private String userId;
        private String email;
        private String orgId;
        private String permission;

        public String getUserId() { return userId; }
        public void setUserId(String userId) { this.userId = userId; }
        public String getEmail() { return email; }
        public void setEmail(String email) { this.email = email; }
        public String getOrgId() { return orgId; }
        public void setOrgId(String orgId) { this.orgId = orgId; }
        public String getPermission() { return permission; }
        public void setPermission(String permission) { this.permission = permission; }
    }

    public static class DowngradeRequest {
        private String permission;

        public String getPermission() { return permission; }
        public void setPermission(String permission) { this.permission = permission; }
    }

    /** {@code restrictToOrgId} null means a fully public link; set means "anyone at
     * that org with the link" -- see AccessControlService.createShareLink. */
    public static class ShareLinkRequest {
        private String permission;
        private String restrictToOrgId;

        public String getPermission() { return permission; }
        public void setPermission(String permission) { this.permission = permission; }
        public String getRestrictToOrgId() { return restrictToOrgId; }
        public void setRestrictToOrgId(String restrictToOrgId) { this.restrictToOrgId = restrictToOrgId; }
    }
}
