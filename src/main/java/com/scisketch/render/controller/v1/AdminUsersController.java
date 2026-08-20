package com.scisketch.render.controller.v1;

import com.scisketch.render.modal.Plan;
import com.scisketch.render.modal.UserRole;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.PlanRepository;
import com.scisketch.render.repository.UsersRepository;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

/**
 * Phase 5b -- role management for already-signed-up accounts. Promotion of
 * existing accounts only, no invite emails, no account creation. Gated
 * entirely by SecurityConfig's /admin/** -> ROLE_ADMIN rule, so no
 * per-method check is needed for read access; the two guards below are
 * about protecting the *admin population itself*, not about who may call
 * this controller.
 */
@RestController
@RequestMapping("/admin/v1/users")
public class AdminUsersController {

    private final UsersRepository usersRepository;
    private final PlanRepository planRepository;

    public AdminUsersController(UsersRepository usersRepository, PlanRepository planRepository) {
        this.usersRepository = usersRepository;
        this.planRepository = planRepository;
    }

    @GetMapping
    public ResponseEntity<?> list() {
        List<Users> all = usersRepository.findAll(Sort.by(Sort.Direction.DESC, "createdAt"));
        List<Map<String, Object>> dtos = all.stream().map(AdminUsersController::toDto).toList();
        return ResponseEntity.ok(dtos);
    }

    /** Phase 4a — the assignable plan list, so the admin UI doesn't hardcode plan codes. */
    @GetMapping("/plans")
    public ResponseEntity<?> listPlans() {
        List<Map<String, Object>> dtos = planRepository.findAllByOrderBySortOrderAsc().stream()
                .map(p -> Map.<String, Object>of(
                        "code", p.getCode(),
                        "name", p.getName(),
                        "maxExportDpi", p.getMaxExportDpi(),
                        "watermarkExports", p.isWatermarkExports()))
                .toList();
        return ResponseEntity.ok(dtos);
    }

    /**
     * Phase 4a — assigns a plan to an already-signed-up account. There is no
     * billing, so this is the only way an account becomes anything but the
     * configured default; same bootstrap shape as 5b's role management, on
     * the same page. Passing a null/blank plan clears the assignment, which
     * returns the account to whatever `entitlements.default-plan` says.
     */
    @PatchMapping("/{id}/plan")
    @Transactional
    public ResponseEntity<?> updatePlan(@PathVariable String id, @RequestBody PlanRequest request) {
        try {
            Users target = usersRepository.findById(id)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));

            String code = request.getPlanCode();
            if (code == null || code.isBlank()) {
                target.setPlan(null);
            } else {
                Plan plan = planRepository.findById(code.trim().toUpperCase())
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown plan"));
                target.setPlan(plan);
            }

            target = usersRepository.save(target);
            return ResponseEntity.ok(toDto(target));
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode())
                    .body(Map.of("error", e.getReason() != null ? e.getReason() : "Request failed"));
        }
    }

    /**
     * Promotes or demotes a signed-up account. Two guards protect the admin
     * population from locking itself out: an admin cannot demote themselves
     * in one click, and the last remaining ADMIN cannot be demoted at all
     * (recoverable only by DB surgery or an ADMIN_SEED_EMAIL restart
     * otherwise). SecurityFilter reads role from the DB on every request,
     * so this takes effect on the target's very next call -- no re-login,
     * no session bump needed.
     */
    @PatchMapping("/{id}/role")
    @Transactional
    public ResponseEntity<?> updateRole(
            @AuthenticationPrincipal String callerId,
            @PathVariable String id,
            @RequestBody RoleRequest request) {
        try {
            UserRole newRole;
            try {
                newRole = UserRole.valueOf((request.getRole() == null ? "" : request.getRole()).trim().toUpperCase());
            } catch (IllegalArgumentException e) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown role");
            }

            Users target = usersRepository.findById(id)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));

            boolean isDemotingFromAdmin = target.getRole() == UserRole.ADMIN && newRole != UserRole.ADMIN;
            if (isDemotingFromAdmin) {
                if (target.getId().equals(callerId)) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "You cannot demote yourself");
                }
                if (usersRepository.countByRole(UserRole.ADMIN) <= 1) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cannot demote the last remaining admin");
                }
            }

            target.setRole(newRole);
            target = usersRepository.save(target);
            return ResponseEntity.ok(toDto(target));
        } catch (ResponseStatusException e) {
            // Spring's default error body omits the reason text unless
            // server.error.include-message is configured (it isn't) --
            // matches S3Controller's own established pattern for making a
            // guard's specific message actually reach the client.
            return ResponseEntity.status(e.getStatusCode())
                    .body(Map.of("error", e.getReason() != null ? e.getReason() : "Request failed"));
        }
    }

    private static Map<String, Object> toDto(Users u) {
        Map<String, Object> dto = new java.util.HashMap<>();
        dto.put("id", u.getId());
        dto.put("email", u.getEmail());
        dto.put("displayName", u.getDisplayName());
        dto.put("role", u.getRole().name());
        // Phase 4a -- null means "no explicit assignment", which resolves through
        // entitlements.default-plan. The UI must show that as its own state, not
        // silently render it as whatever the default happens to be right now.
        dto.put("planCode", u.getPlan() != null ? u.getPlan().getCode() : null);
        dto.put("createdAt", u.getCreatedAt() != null ? u.getCreatedAt().toString() : null);
        dto.put("lastLoginAt", u.getLastLoginAt() != null ? u.getLastLoginAt().toString() : null);
        return dto;
    }

    public static class RoleRequest {
        private String role;

        public String getRole() { return role; }
        public void setRole(String role) { this.role = role; }
    }

    public static class PlanRequest {
        private String planCode;

        public String getPlanCode() { return planCode; }
        public void setPlanCode(String planCode) { this.planCode = planCode; }
    }
}
