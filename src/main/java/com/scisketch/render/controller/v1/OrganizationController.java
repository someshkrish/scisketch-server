package com.scisketch.render.controller.v1;

import com.scisketch.render.modal.FileCategory;
import com.scisketch.render.modal.MembershipRole;
import com.scisketch.render.modal.MembershipStatus;
import com.scisketch.render.modal.OrgJoinRequest;
import com.scisketch.render.modal.OrgMembership;
import com.scisketch.render.modal.OrgStaff;
import com.scisketch.render.modal.Organization;
import com.scisketch.render.modal.NotificationType;
import com.scisketch.render.repository.FileAssetRepository;
import com.scisketch.render.repository.OrgMembershipRepository;
import com.scisketch.render.repository.OrgStaffRepository;
import com.scisketch.render.repository.OrganizationRepository;
import com.scisketch.render.service.InvitationService;
import com.scisketch.render.service.NotificationService;
import com.scisketch.render.service.OrganizationService;
import com.scisketch.render.service.PlanCatalog;
import com.scisketch.render.service.PlanDefinition;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Organization Management API — members/security-settings/plan for a
 * workspace. Matches the client contract exactly (see the implementation plan
 * and DOCUMENTATION.md §11); do not change these shapes without checking with
 * the client counterpart first.
 *
 * <p>Distinct from {@link AdminUsersController}, the legacy platform staff
 * panel (unrelated {@code OrgStaff} concept).</p>
 *
 * <p><b>Access model, per explicit request:</b> {@code /me/memberships} is the
 * one exception, visible to any member (it's how the workspace picker itself
 * works, and carries the caller's own {@code role} in each org so the client
 * can decide whether to even show the "Organization" nav item — a plain
 * MEMBER shouldn't see it at all). Every other endpoint here — org details,
 * members list, security settings, plan — requires the caller be OWNER or
 * ADMIN in that org; a plain MEMBER gets 403 even if they hit the URL
 * directly. Changing a member's role (promote/demote between ADMIN and
 * MEMBER) is OWNER-only — an ADMIN can view everything above but cannot
 * change anyone's role, and the OWNER's own role can't be changed through
 * this endpoint at all.</p>
 */
@RestController
@RequestMapping("/organizations/v1")
public class OrganizationController {

    private static final List<FileCategory> STORAGE_EXCLUDED_CATEGORIES =
            List.of(FileCategory.EXPORT, FileCategory.PUBLISHED_TEMPLATE);
    private static final double MB_PER_GB = 1024.0;

    private final OrganizationRepository organizationRepository;
    private final OrgMembershipRepository orgMembershipRepository;
    private final OrgStaffRepository orgStaffRepository;
    private final FileAssetRepository fileAssetRepository;
    private final PlanCatalog planCatalog;
    private final OrganizationService organizationService;
    private final InvitationService invitationService;
    private final NotificationService notificationService;

    public OrganizationController(OrganizationRepository organizationRepository,
            OrgMembershipRepository orgMembershipRepository,
            OrgStaffRepository orgStaffRepository,
            FileAssetRepository fileAssetRepository,
            PlanCatalog planCatalog,
            OrganizationService organizationService,
            InvitationService invitationService,
            NotificationService notificationService) {
        this.organizationRepository = organizationRepository;
        this.orgMembershipRepository = orgMembershipRepository;
        this.orgStaffRepository = orgStaffRepository;
        this.fileAssetRepository = fileAssetRepository;
        this.planCatalog = planCatalog;
        this.organizationService = organizationService;
        this.invitationService = invitationService;
        this.notificationService = notificationService;
    }

    @GetMapping("/me/memberships")
    public ResponseEntity<?> myMemberships(@AuthenticationPrincipal String userId) {
        List<OrgMembership> memberships = orgMembershipRepository.findByUser_IdAndStatus(userId, MembershipStatus.ACTIVE);
        List<Map<String, Object>> dtos = memberships.stream().map(m -> {
            Organization org = m.getOrg();
            Map<String, Object> dto = new HashMap<>();
            dto.put("id", org.getId());
            dto.put("name", org.getName());
            dto.put("isHome", m.isHomeOrg());
            dto.put("memberCount", orgMembershipRepository.countByOrg_IdAndStatus(org.getId(), MembershipStatus.ACTIVE));
            dto.put("planName", org.getPlanName());
            // The caller's own role in THIS org -- lets the client decide whether to
            // show the "Organization" nav item at all (MEMBER shouldn't see it) without
            // needing a separate round trip. See the class docstring's access model.
            dto.put("role", m.getRole().name());
            return dto;
        }).toList();
        return ResponseEntity.ok(dtos);
    }

    @GetMapping("/{orgId}")
    public ResponseEntity<?> getOrganization(@AuthenticationPrincipal String userId, @PathVariable String orgId) {
        try {
            Organization org = organizationService.requireManagerMembership(userId, orgId).getOrg();
            Map<String, Object> dto = new HashMap<>();
            dto.put("id", org.getId());
            dto.put("name", org.getName());
            dto.put("planName", org.getPlanName());
            dto.put("seatsTotal", organizationService.effectiveSeatsTotal(org));
            dto.put("memberCount", orgMembershipRepository.countByOrg_IdAndStatus(orgId, MembershipStatus.ACTIVE));
            return ResponseEntity.ok(dto);
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode())
                    .body(Map.of("error", e.getReason() != null ? e.getReason() : "Request failed"));
        }
    }

    /** Paginated — 10 members per page by default. Same {@code content}/{@code totalElements}/
     * {@code number}/{@code last} Spring Data Page shape the client already consumes for
     * sketch/template/graph lists (see e.g. SketchGrid.jsx's infinite scroll). */
    @GetMapping("/{orgId}/members")
    public ResponseEntity<?> members(
            @AuthenticationPrincipal String userId,
            @PathVariable String orgId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {
        try {
            organizationService.requireManagerMembership(userId, orgId);
            Pageable pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.ASC, "joinedAt"));
            Page<OrgMembership> members = orgMembershipRepository.findByOrg_IdAndStatus(orgId, MembershipStatus.ACTIVE, pageable);
            Page<Map<String, Object>> dtoPage = members.map(m -> {
                Map<String, Object> dto = new HashMap<>();
                dto.put("id", m.getUser().getId());
                dto.put("name", m.getUser().getDisplayName());
                dto.put("email", m.getUser().getEmail());
                dto.put("role", m.getRole().name());
                return dto;
            });
            return ResponseEntity.ok(dtoPage);
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode())
                    .body(Map.of("error", e.getReason() != null ? e.getReason() : "Request failed"));
        }
    }

    /** Backs the (not-yet-built) file/folder share dialog's "add people from
     * {org}" picker — deliberately MEMBER-level (any active role), unlike
     * {@code GET .../members} above, since sharing a file isn't an
     * org-management action. {@code q} is optional; blank returns every
     * active member (minus the caller) alphabetically. Input sanitization
     * (length cap, LIKE-metacharacter escaping, page-size clamping) all
     * happens in {@code OrganizationService.searchActiveMembers}. */
    @GetMapping("/{orgId}/members/search")
    public ResponseEntity<?> searchMembers(
            @AuthenticationPrincipal String userId,
            @PathVariable String orgId,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {
        try {
            Page<OrgMembership> results = organizationService.searchActiveMembers(orgId, userId, q, page, size);
            Page<Map<String, Object>> dtoPage = results.map(m -> {
                Map<String, Object> dto = new HashMap<>();
                dto.put("id", m.getUser().getId());
                dto.put("name", m.getUser().getDisplayName());
                dto.put("email", m.getUser().getEmail());
                return dto;
            });
            return ResponseEntity.ok(dtoPage);
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode())
                    .body(Map.of("error", e.getReason() != null ? e.getReason() : "Request failed"));
        }
    }

    @GetMapping("/{orgId}/security-settings")
    public ResponseEntity<?> getSecuritySettings(@AuthenticationPrincipal String userId, @PathVariable String orgId) {
        try {
            Organization org = organizationService.requireManagerMembership(userId, orgId).getOrg();
            return ResponseEntity.ok(securitySettingsDto(org));
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode())
                    .body(Map.of("error", e.getReason() != null ? e.getReason() : "Request failed"));
        }
    }

    /**
     * Stores the three flags; does not enforce them anywhere yet (no login-time
     * SSO check, no share-time external-sharing block, no export-time member
     * check) — see DOCUMENTATION.md §11's "Explicitly out of scope."
     */
    @PatchMapping("/{orgId}/security-settings")
    public ResponseEntity<?> updateSecuritySettings(
            @AuthenticationPrincipal String userId,
            @PathVariable String orgId,
            @RequestBody SecuritySettingsRequest request) {
        try {
            Organization org = organizationService.requireManagerMembership(userId, orgId).getOrg();
            if (request.getAllowExternalSharing() != null) {
                org.setAllowExternalSharing(request.getAllowExternalSharing());
            }
            if (request.getRequireSso() != null) {
                org.setRequireSso(request.getRequireSso());
            }
            if (request.getRestrictExportsToMembers() != null) {
                org.setRestrictExportsToMembers(request.getRestrictExportsToMembers());
            }
            org = organizationRepository.save(org);
            return ResponseEntity.ok(securitySettingsDto(org));
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode())
                    .body(Map.of("error", e.getReason() != null ? e.getReason() : "Request failed"));
        }
    }

    @GetMapping("/{orgId}/plan")
    public ResponseEntity<?> getPlan(@AuthenticationPrincipal String userId, @PathVariable String orgId) {
        try {
            Organization org = organizationService.requireManagerMembership(userId, orgId).getOrg();
            PlanDefinition plan = planCatalog.find(org.getPlanName())
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Unknown plan"));

            long seatsUsed = orgMembershipRepository.countByOrg_IdAndStatus(orgId, MembershipStatus.ACTIVE);
            // What was actually CREATED in this workspace (files.org_id), not a rollup
            // of every member's total personal storage -- see FileAssetRepository's
            // sumSizeMbForOrg doc for why that would double/under-count.
            double storageUsedMb = fileAssetRepository.sumSizeMbForOrg(orgId, STORAGE_EXCLUDED_CATEGORIES);

            Map<String, Object> dto = new HashMap<>();
            dto.put("planId", plan.code());
            dto.put("planName", plan.name());
            // No billing system exists yet -- these are static placeholders, not
            // fabricated real figures. See PlanDefinition's docstring.
            dto.put("priceMonthly", plan.priceMonthly());
            dto.put("priceAnnual", plan.priceAnnual());
            dto.put("renewsOn", "N/A");
            dto.put("seatsUsed", seatsUsed);
            dto.put("seatsTotal", organizationService.effectiveSeatsTotal(org));
            // Seats held by the org's active invite code's allocation, not yet
            // converted into real ACTIVE memberships -- see InvitationService's
            // reservedSeats(). Shown as a distinct "reserved" band on the License
            // page (different shade of green from "used"), not folded into seatsUsed.
            dto.put("seatsReserved", invitationService.reservedSeats(orgId));
            dto.put("storageUsedGb", storageUsedMb / MB_PER_GB);
            dto.put("storageTotalGb", roundToTwoDecimals(plan.storageQuotaGb()));
            return ResponseEntity.ok(dto);
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode())
                    .body(Map.of("error", e.getReason() != null ? e.getReason() : "Request failed"));
        }
    }

    /**
     * Promotes/demotes a member between ADMIN and MEMBER — OWNER-only (an ADMIN
     * can view the members list but not change anyone's role), and the OWNER's
     * own role can't be touched through this endpoint at all. Deliberately does
     * not support granting/revoking OWNER itself — that's a bigger decision
     * (multiple owners? transfer ownership?) that wasn't asked for here.
     */
    @PatchMapping("/{orgId}/members/{userId}/role")
    @Transactional
    public ResponseEntity<?> updateMemberRole(
            @AuthenticationPrincipal String callerId,
            @PathVariable String orgId,
            @PathVariable String userId,
            @RequestBody MemberRoleRequest request) {
        try {
            OrgMembership caller = organizationService.requireManagerMembership(callerId, orgId);
            if (caller.getRole() != MembershipRole.OWNER) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the organization owner can change member roles");
            }

            MembershipRole newRole;
            try {
                newRole = MembershipRole.valueOf((request.getRole() == null ? "" : request.getRole()).trim().toUpperCase());
            } catch (IllegalArgumentException e) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "role must be ADMIN or MEMBER");
            }
            if (newRole == MembershipRole.OWNER) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cannot grant ownership through this endpoint");
            }

            OrgMembership target = orgMembershipRepository.findByOrg_IdAndUser_Id(orgId, userId)
                    .filter(m -> m.getStatus() == MembershipStatus.ACTIVE)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Member not found"));
            if (target.getRole() == MembershipRole.OWNER) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cannot change the owner's role");
            }

            target.setRole(newRole);
            target = orgMembershipRepository.save(target);

            Map<String, Object> dto = new HashMap<>();
            dto.put("id", target.getUser().getId());
            dto.put("role", target.getRole().name());
            return ResponseEntity.ok(dto);
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode())
                    .body(Map.of("error", e.getReason() != null ? e.getReason() : "Request failed"));
        }
    }

    /**
     * Removes a member from the org — OWNER-only, same permission model as
     * {@link #updateMemberRole}: an ADMIN can view the members list but not act on
     * anyone in it, and the OWNER can't be removed through this endpoint (there's no
     * ownership-transfer flow yet, so removing the owner would orphan the org). Use
     * {@link #leaveOrganization} to remove yourself instead — this endpoint refuses
     * a caller acting on their own membership so the two flows (and their different
     * rules) never overlap.
     *
     * <p>Soft-deletes: flips status to REMOVED and stamps removedAt rather than
     * deleting the row, consistent with every other revocation in this codebase
     * (see AccessControlService). Also drops any {@link OrgStaff} grant the member
     * held for this org — leaving it behind would let a removed member keep the
     * legacy admin panel / licensing bypass for an org they're no longer part of.
     * Notifies the removed member ({@link NotificationType#ORG_MEMBER_REMOVED}) so
     * they learn about it even if they're not looking at this org right now.</p>
     */
    @DeleteMapping("/{orgId}/members/{userId}")
    @Transactional
    public ResponseEntity<?> removeMember(
            @AuthenticationPrincipal String callerId,
            @PathVariable String orgId,
            @PathVariable String userId) {
        try {
            OrgMembership caller = organizationService.requireManagerMembership(callerId, orgId);
            if (caller.getRole() != MembershipRole.OWNER) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the organization owner can remove members");
            }
            if (callerId.equals(userId)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use the leave-organization action to remove yourself");
            }

            OrgMembership target = orgMembershipRepository.findByOrg_IdAndUser_Id(orgId, userId)
                    .filter(m -> m.getStatus() == MembershipStatus.ACTIVE)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Member not found"));
            if (target.getRole() == MembershipRole.OWNER) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cannot remove the organization owner");
            }

            target.setStatus(MembershipStatus.REMOVED);
            target.setRemovedAt(LocalDateTime.now());
            orgMembershipRepository.save(target);
            orgStaffRepository.findByOrg_IdAndUser_Id(orgId, userId).ifPresent(orgStaffRepository::delete);

            notificationService.create(target.getUser(), NotificationType.ORG_MEMBER_REMOVED,
                    Map.of("orgName", target.getOrg().getName()), target.getOrg(), "MEMBERSHIP", target.getId());

            return ResponseEntity.ok(Map.of("success", true));
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode())
                    .body(Map.of("error", e.getReason() != null ? e.getReason() : "Request failed"));
        }
    }

    /**
     * Lets the caller leave an org they belong to — any active role (ADMIN or
     * MEMBER) may call this for themselves, unlike {@link #removeMember} which is
     * OWNER-acting-on-someone-else only. Two cases are refused, both because there's
     * no ownership-transfer flow yet: the org is the caller's home workspace (created
     * at signup, always OWNER/ACTIVE for the life of the account — see OrgMembership's
     * docstring), or the caller is that org's OWNER outright.
     *
     * <p>Notifies every remaining OWNER/ADMIN of the org ({@link NotificationType#ORG_MEMBER_LEFT}) --
     * queried after the leaver's own row is already saved as REMOVED, so the leaver (even if
     * they were an ADMIN) is never one of their own recipients.</p>
     */
    @DeleteMapping("/{orgId}/leave")
    @Transactional
    public ResponseEntity<?> leaveOrganization(@AuthenticationPrincipal String userId, @PathVariable String orgId) {
        try {
            OrgMembership membership = organizationService.requireActiveMembership(userId, orgId);
            if (membership.isHomeOrg()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "You can't leave your home workspace");
            }
            if (membership.getRole() == MembershipRole.OWNER) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Transfer ownership before leaving this organization");
            }

            membership.setStatus(MembershipStatus.REMOVED);
            membership.setRemovedAt(LocalDateTime.now());
            orgMembershipRepository.save(membership);
            orgStaffRepository.findByOrg_IdAndUser_Id(orgId, userId).ifPresent(orgStaffRepository::delete);

            Organization org = membership.getOrg();
            Map<String, String> params = Map.of("orgName", org.getName(), "memberName", membership.getUser().getDisplayName());
            orgMembershipRepository.findByOrg_IdAndStatus(orgId, MembershipStatus.ACTIVE).stream()
                    .filter(m -> m.getRole() == MembershipRole.OWNER || m.getRole() == MembershipRole.ADMIN)
                    .forEach(manager -> notificationService.create(manager.getUser(), NotificationType.ORG_MEMBER_LEFT,
                            params, org, "MEMBERSHIP", membership.getId()));

            return ResponseEntity.ok(Map.of("success", true));
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode())
                    .body(Map.of("error", e.getReason() != null ? e.getReason() : "Request failed"));
        }
    }

    /** Generates a fresh 6-character join code for this org, revoking whatever was
     * active before. OWNER/ADMIN only. Shared out of band (no mail integration
     * yet). {@code allocation} is required and is capped at the org's currently
     * available seats (seatsTotal minus seatsUsed, the old code's reservation
     * already freed by the revoke above) — enforced in
     * {@code InvitationService.generateCode}, not just here.
     *
     * <p>The code travels to the client as base64 under the deliberately
     * unlabeled wire key {@code _c} (not {@code codeBase64}) — decode with
     * {@code atob()}/{@code Base64.decode} client-side. Note the wire key is
     * obscurity, not protection: base64 is an encoding, not encryption (see
     * {@code InvitationService}'s class docstring for why that's an accepted
     * tradeoff regardless); the same key and encoding is used consistently in
     * {@link #getInviteCodeStatus}, which is how a re-opened modal shows a
     * still-live code again. */
    @PostMapping("/{orgId}/invite-code")
    public ResponseEntity<?> generateInviteCode(
            @AuthenticationPrincipal String userId, @PathVariable String orgId, @RequestBody GenerateInviteCodeRequest request) {
        try {
            InvitationService.GeneratedCode generated = invitationService.generateCode(orgId, userId, request.getAllocation());
            String codeBase64 = Base64.getEncoder().encodeToString(generated.rawCode().getBytes(StandardCharsets.UTF_8));
            return ResponseEntity.ok(Map.of(
                    "_c", codeBase64,
                    "allocation", generated.allocation(),
                    "expiresAt", generated.expiresAt().toString()));
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode())
                    .body(Map.of("error", e.getReason() != null ? e.getReason() : "Request failed"));
        }
    }

    @DeleteMapping("/{orgId}/invite-code")
    public ResponseEntity<?> revokeInviteCode(@AuthenticationPrincipal String userId, @PathVariable String orgId) {
        try {
            invitationService.revokeCode(orgId, userId);
            return ResponseEntity.ok(Map.of("success", true));
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode())
                    .body(Map.of("error", e.getReason() != null ? e.getReason() : "Request failed"));
        }
    }

    /** So the invite modal can show "an active code already exists" on reopen
     * without re-generating one -- {@code _c} is the same base64 form under the
     * same deliberately unlabeled key described on {@link #generateInviteCode},
     * decoded client-side. */
    @GetMapping("/{orgId}/invite-code")
    public ResponseEntity<?> getInviteCodeStatus(@AuthenticationPrincipal String userId, @PathVariable String orgId) {
        try {
            InvitationService.ActiveCodeStatus status = invitationService.getActiveCodeStatus(orgId, userId);
            Map<String, Object> dto = new HashMap<>();
            dto.put("active", status.active());
            dto.put("allocation", status.allocation());
            dto.put("redeemed", status.redeemed());
            dto.put("expiresAt", status.expiresAt() != null ? status.expiresAt().toString() : null);
            dto.put("_c", status.codeBase64());
            return ResponseEntity.ok(dto);
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode())
                    .body(Map.of("error", e.getReason() != null ? e.getReason() : "Request failed"));
        }
    }

    /** Not org-scoped in the URL — the caller only has a code, not an org id;
     * which org it's for is resolved from the code itself. */
    @PostMapping("/join-requests")
    public ResponseEntity<?> submitJoinCode(@AuthenticationPrincipal String userId, @RequestBody JoinCodeRequest request) {
        try {
            OrgJoinRequest joinRequest = invitationService.submitCode(userId, request.getCode());
            return ResponseEntity.ok(joinRequestDto(joinRequest));
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode())
                    .body(Map.of("error", e.getReason() != null ? e.getReason() : "Request failed"));
        }
    }

    @GetMapping("/{orgId}/join-requests")
    public ResponseEntity<?> pendingJoinRequests(@AuthenticationPrincipal String userId, @PathVariable String orgId) {
        try {
            List<Map<String, Object>> dtos = invitationService.listPendingRequests(orgId, userId).stream()
                    .map(this::joinRequestDto)
                    .toList();
            return ResponseEntity.ok(dtos);
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode())
                    .body(Map.of("error", e.getReason() != null ? e.getReason() : "Request failed"));
        }
    }

    @GetMapping("/{orgId}/join-requests/{requestId}")
    public ResponseEntity<?> getJoinRequest(
            @AuthenticationPrincipal String userId, @PathVariable String orgId, @PathVariable String requestId) {
        try {
            OrgJoinRequest request = invitationService.getRequest(orgId, requestId, userId);
            return ResponseEntity.ok(joinRequestDto(request));
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode())
                    .body(Map.of("error", e.getReason() != null ? e.getReason() : "Request failed"));
        }
    }

    @PatchMapping("/{orgId}/join-requests/{requestId}")
    public ResponseEntity<?> decideJoinRequest(
            @AuthenticationPrincipal String userId,
            @PathVariable String orgId,
            @PathVariable String requestId,
            @RequestBody JoinRequestDecisionRequest request) {
        try {
            boolean approve = "APPROVE".equalsIgnoreCase(request.getDecision());
            if (!approve && !"REJECT".equalsIgnoreCase(request.getDecision())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "decision must be APPROVE or REJECT");
            }
            OrgJoinRequest decided = invitationService.decide(orgId, requestId, userId, approve);
            return ResponseEntity.ok(joinRequestDto(decided));
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode())
                    .body(Map.of("error", e.getReason() != null ? e.getReason() : "Request failed"));
        }
    }

    @GetMapping("/plan-tiers")
    public ResponseEntity<?> planTiers() {
        List<Map<String, Object>> dtos = planCatalog.listAll().stream().map(plan -> {
            Map<String, Object> dto = new HashMap<>();
            dto.put("id", plan.code());
            dto.put("name", plan.name());
            dto.put("priceMonthly", plan.priceMonthly());
            dto.put("priceAnnual", plan.priceAnnual());
            dto.put("features", List.copyOf(plan.features()));
            return dto;
        }).toList();
        return ResponseEntity.ok(dtos);
    }

    private static double roundToTwoDecimals(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private Map<String, Object> securitySettingsDto(Organization org) {
        Map<String, Object> dto = new HashMap<>();
        dto.put("allowExternalSharing", org.isAllowExternalSharing());
        dto.put("requireSso", org.isRequireSso());
        dto.put("restrictExportsToMembers", org.isRestrictExportsToMembers());
        return dto;
    }

    private Map<String, Object> joinRequestDto(OrgJoinRequest request) {
        Map<String, Object> dto = new HashMap<>();
        dto.put("id", request.getId());
        dto.put("orgId", request.getOrg().getId());
        dto.put("orgName", request.getOrg().getName());
        dto.put("requestingUserId", request.getRequestingUser().getId());
        dto.put("requestingUserName", request.getRequestingUser().getDisplayName());
        dto.put("requestingUserEmail", request.getRequestingUser().getEmail());
        dto.put("status", request.getStatus().name());
        dto.put("createdAt", request.getCreatedAt().toString());
        if (request.getDecidedBy() != null) {
            dto.put("decidedByUserId", request.getDecidedBy().getId());
            dto.put("decidedAt", request.getDecidedAt().toString());
        }
        return dto;
    }

    public static class SecuritySettingsRequest {
        private Boolean allowExternalSharing;
        private Boolean requireSso;
        private Boolean restrictExportsToMembers;

        public Boolean getAllowExternalSharing() { return allowExternalSharing; }
        public void setAllowExternalSharing(Boolean allowExternalSharing) { this.allowExternalSharing = allowExternalSharing; }
        public Boolean getRequireSso() { return requireSso; }
        public void setRequireSso(Boolean requireSso) { this.requireSso = requireSso; }
        public Boolean getRestrictExportsToMembers() { return restrictExportsToMembers; }
        public void setRestrictExportsToMembers(Boolean restrictExportsToMembers) { this.restrictExportsToMembers = restrictExportsToMembers; }
    }

    public static class MemberRoleRequest {
        private String role;

        public String getRole() { return role; }
        public void setRole(String role) { this.role = role; }
    }

    public static class GenerateInviteCodeRequest {
        private Integer allocation;

        public Integer getAllocation() { return allocation; }
        public void setAllocation(Integer allocation) { this.allocation = allocation; }
    }

    public static class JoinCodeRequest {
        private String code;

        public String getCode() { return code; }
        public void setCode(String code) { this.code = code; }
    }

    public static class JoinRequestDecisionRequest {
        private String decision;

        public String getDecision() { return decision; }
        public void setDecision(String decision) { this.decision = decision; }
    }
}
