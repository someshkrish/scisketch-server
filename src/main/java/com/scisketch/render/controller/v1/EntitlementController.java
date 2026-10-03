package com.scisketch.render.controller.v1;

import com.scisketch.render.security.apitoken.TokenScope;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.UsersRepository;
import com.scisketch.render.service.CurrentOrgResolver;
import com.scisketch.render.service.Entitlement;
import com.scisketch.render.service.EntitlementService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

/**
 * Phase 4a — the client's single source of truth for what it may do.
 * Resolved fresh on every call rather than baked into the JWT at login, so
 * a plan change takes effect on the next request with no re-login —
 * matching the property Phase 2 and 5b already proved live for roles.
 *
 * <p>Authenticated-only via SecurityConfig's {@code .anyRequest().authenticated()}
 * catch-all; it is neither {@code permitAll} nor under {@code /admin/**}.</p>
 *
 * <p><b>This endpoint is a courtesy to the UI, never the enforcement.</b>
 * Every limit it reports is independently re-resolved server-side at the
 * point of use — a client that lies about its own entitlement gains
 * nothing.</p>
 */
@RestController
@RequestMapping("/entitlements/v1")
public class EntitlementController {

    private final UsersRepository usersRepository;
    private final EntitlementService entitlementService;
    private final CurrentOrgResolver currentOrgResolver;

    public EntitlementController(UsersRepository usersRepository, EntitlementService entitlementService,
            CurrentOrgResolver currentOrgResolver) {
        this.usersRepository = usersRepository;
        this.entitlementService = entitlementService;
        this.currentOrgResolver = currentOrgResolver;
    }

    @TokenScope("profile:read")
    @GetMapping("/me")
    public ResponseEntity<?> me(@AuthenticationPrincipal String userId) {
        Users user = usersRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User not found"));

        Entitlement entitlement = entitlementService.resolve(user, currentOrgResolver.resolve(userId));

        return ResponseEntity.ok(Map.of(
                "planCode", entitlement.planCode(),
                "planName", entitlement.planName(),
                "maxExportDpi", entitlement.maxExportDpi(),
                "watermarkExports", entitlement.watermarkExports(),
                "features", List.copyOf(entitlement.features())));
    }
}
