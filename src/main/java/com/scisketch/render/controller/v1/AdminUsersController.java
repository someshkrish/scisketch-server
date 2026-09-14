package com.scisketch.render.controller.v1;

import com.scisketch.render.modal.MembershipStatus;
import com.scisketch.render.modal.OrgMembership;
import com.scisketch.render.modal.OrgStaff;
import com.scisketch.render.modal.Organization;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.OrgMembershipRepository;
import com.scisketch.render.repository.OrgStaffRepository;
import com.scisketch.render.repository.OrganizationRepository;
import com.scisketch.render.repository.UsersRepository;
import com.scisketch.render.service.CurrentOrgResolver;
import com.scisketch.render.service.PlanCatalog;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Legacy platform admin panel — rescoped from platform-wide role management to
 * org-scoped staff management (see DOCUMENTATION.md §11 for why
 * {@code UserRole.ADMIN} was replaced with {@link OrgStaff}). {@code list()}
 * and promotion now only ever see members of the caller's own active org —
 * "no cross-org allowed."
 *
 * <p>Distinct from the new Organization Management API
 * ({@code OrganizationController}): that surface is member/plan/security-settings
 * for any member of a workspace they belong to; this one is specifically the
 * legacy platform staff panel, gated by {@code ROLE_ADMIN} in SecurityConfig.
 * Its frontend (still on the old per-user role/plan model) has not been
 * reworked for this — that's tracked separately, not done here.</p>
 */
@RestController
@RequestMapping("/admin/v1/users")
public class AdminUsersController {

    private final UsersRepository usersRepository;
    private final OrgMembershipRepository orgMembershipRepository;
    private final OrgStaffRepository orgStaffRepository;
    private final OrganizationRepository organizationRepository;
    private final PlanCatalog planCatalog;
    private final CurrentOrgResolver currentOrgResolver;

    public AdminUsersController(UsersRepository usersRepository,
            OrgMembershipRepository orgMembershipRepository,
            OrgStaffRepository orgStaffRepository,
            OrganizationRepository organizationRepository,
            PlanCatalog planCatalog,
            CurrentOrgResolver currentOrgResolver) {
        this.usersRepository = usersRepository;
        this.orgMembershipRepository = orgMembershipRepository;
        this.orgStaffRepository = orgStaffRepository;
        this.organizationRepository = organizationRepository;
        this.planCatalog = planCatalog;
        this.currentOrgResolver = currentOrgResolver;
    }

    @GetMapping
    public ResponseEntity<?> list(@AuthenticationPrincipal String callerId) {
        try {
            String activeOrgId = requireActiveOrg(callerId);
            List<OrgMembership> members = orgMembershipRepository.findByOrg_IdAndStatus(activeOrgId, MembershipStatus.ACTIVE);
            List<Map<String, Object>> dtos = members.stream()
                    .map(m -> toDto(m.getUser(), activeOrgId))
                    .toList();
            return ResponseEntity.ok(dtos);
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode())
                    .body(Map.of("error", e.getReason() != null ? e.getReason() : "Request failed"));
        }
    }

    /** The assignable plan list, so the admin UI doesn't hardcode plan codes. */
    @GetMapping("/plans")
    public ResponseEntity<?> listPlans() {
        List<Map<String, Object>> dtos = planCatalog.listAll().stream()
                .map(p -> Map.<String, Object>of(
                        "code", p.code(),
                        "name", p.name(),
                        "maxExportDpi", p.maxExportDpi(),
                        "watermarkExports", p.watermarkExports()))
                .toList();
        return ResponseEntity.ok(dtos);
    }

    /** Assigns a plan to the caller's active ORG (was: to one user, before plans became org-scoped). */
    @PatchMapping("/org/plan")
    @Transactional
    public ResponseEntity<?> updateOrgPlan(@AuthenticationPrincipal String callerId, @RequestBody PlanRequest request) {
        try {
            String activeOrgId = requireActiveOrg(callerId);
            Organization org = organizationRepository.findById(activeOrgId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Org not found"));

            String code = request.getPlanCode();
            if (code == null || code.isBlank()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "planCode is required");
            }
            String normalized = code.trim().toUpperCase();
            planCatalog.find(normalized)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown plan"));

            // additionalSeats (extra purchased seats) is independent of the plan tier
            // and deliberately untouched here -- switching plans doesn't forfeit them.
            org.setPlanName(normalized);
            organizationRepository.save(org);
            return ResponseEntity.ok(Map.of("planCode", org.getPlanName()));
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode())
                    .body(Map.of("error", e.getReason() != null ? e.getReason() : "Request failed"));
        }
    }

    /**
     * Promotes or demotes a member of the caller's active org to/from staff.
     * Three guards protect the staff population from locking itself out or
     * reaching across orgs: cannot self-demote in one click, cannot demote the
     * last remaining staff member of that org, and the target must already be
     * an ACTIVE member of the caller's active org (rejects cross-org promotion
     * outright — the requirement from DOCUMENTATION.md §11).
     */
    @PatchMapping("/{id}/staff")
    @Transactional
    public ResponseEntity<?> updateStaff(
            @AuthenticationPrincipal String callerId,
            @PathVariable String id,
            @RequestBody StaffRequest request) {
        try {
            String activeOrgId = requireActiveOrg(callerId);

            boolean isTargetMember = orgMembershipRepository.existsByOrg_IdAndUser_IdAndStatus(
                    activeOrgId, id, MembershipStatus.ACTIVE);
            if (!isTargetMember) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "User is not a member of your organization");
            }

            boolean currentlyStaff = orgStaffRepository.existsByOrg_IdAndUser_Id(activeOrgId, id);
            boolean wantsStaff = request.isStaff();

            if (currentlyStaff && !wantsStaff) {
                if (id.equals(callerId)) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "You cannot demote yourself");
                }
                if (orgStaffRepository.countByOrg_Id(activeOrgId) <= 1) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cannot demote the last remaining staff member");
                }
                orgStaffRepository.findByOrg_IdAndUser_Id(activeOrgId, id).ifPresent(orgStaffRepository::delete);
            } else if (!currentlyStaff && wantsStaff) {
                Users target = usersRepository.findById(id)
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));
                Users granter = usersRepository.findById(callerId)
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Caller not found"));
                Organization org = organizationRepository.findById(activeOrgId)
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Org not found"));

                OrgStaff staff = new OrgStaff();
                staff.setOrg(org);
                staff.setUser(target);
                staff.setGrantedBy(granter);
                staff.setGrantedAt(LocalDateTime.now());
                orgStaffRepository.save(staff);
            }

            Users target = usersRepository.findById(id)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));
            return ResponseEntity.ok(toDto(target, activeOrgId));
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode())
                    .body(Map.of("error", e.getReason() != null ? e.getReason() : "Request failed"));
        }
    }

    private String requireActiveOrg(String callerId) {
        String activeOrgId = currentOrgResolver.resolve(callerId);
        if (activeOrgId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "No active organization");
        }
        return activeOrgId;
    }

    private Map<String, Object> toDto(Users u, String activeOrgId) {
        Map<String, Object> dto = new HashMap<>();
        dto.put("id", u.getId());
        dto.put("email", u.getEmail());
        dto.put("displayName", u.getDisplayName());
        dto.put("isStaff", orgStaffRepository.existsByOrg_IdAndUser_Id(activeOrgId, u.getId()));
        dto.put("createdAt", u.getCreatedAt() != null ? u.getCreatedAt().toString() : null);
        dto.put("lastLoginAt", u.getLastLoginAt() != null ? u.getLastLoginAt().toString() : null);
        return dto;
    }

    public static class StaffRequest {
        private boolean staff;

        public boolean isStaff() { return staff; }
        public void setStaff(boolean staff) { this.staff = staff; }
    }

    public static class PlanRequest {
        private String planCode;

        public String getPlanCode() { return planCode; }
        public void setPlanCode(String planCode) { this.planCode = planCode; }
    }
}
