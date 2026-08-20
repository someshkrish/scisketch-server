package com.scisketch.render.service;

import com.scisketch.render.modal.Plan;
import com.scisketch.render.modal.UserRole;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.PlanRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.Arrays;
import java.util.Set;
import java.util.logging.Logger;
import java.util.stream.Collectors;

/**
 * Phase 4a — <b>the</b> place an entitlement is decided. Every gated call
 * site (export DPI, watermarking, feature gates) resolves through here and
 * reads the resulting {@link Entitlement}; none of them re-derives an
 * answer from {@code role} or {@code plan} on its own.
 *
 * <p><b>Why that matters, and Salt's instruction behind it (2026-08-18):</b>
 * the ADMIN bypass is one branch at the top of {@link #resolve} — not an
 * {@code if (admin)} sprinkled through each gated path. Scattered bypasses
 * are how one gets missed and an admin hits a paywall mid-demo, and they
 * make "is admin actually unrestricted everywhere?" unanswerable without
 * reading every call site.</p>
 *
 * <p>Resolution is per-request and never cached into the JWT or
 * {@code AuthProfile}. Phase 2 and Phase 5b both proved live that a role
 * change takes effect on the very next request with no re-login; minting
 * entitlements at login would quietly regress that for plan changes.</p>
 */
@Service
public class EntitlementService {

    private static final Logger LOGGER = Logger.getLogger(EntitlementService.class.getName());

    private final PlanRepository planRepository;

    /**
     * Which plan an account with no explicitly assigned plan resolves to.
     * Exists as a property so a whole install can be flipped between
     * "gated" and "unrestricted-until-billing-exists" without a migration
     * — there is no billing yet, so every real account is unassigned.
     */
    @Value("${entitlements.default-plan:FREE}")
    private String defaultPlanCode;

    public EntitlementService(PlanRepository planRepository) {
        this.planRepository = planRepository;
    }

    public Entitlement resolve(Users user) {
        // ── THE ADMIN BYPASS. Exactly one branch, deliberately. ──────────
        // Salt, 2026-08-18: "In admin mode the licence check is bypassed and
        // every tool is available." Note this reads the role, not the plan —
        // an ADMIN sitting on the FREE plan row is still unrestricted, and
        // 4a's accept criteria test exactly that so this can never quietly
        // migrate into plan data.
        if (user != null && user.getRole() == UserRole.ADMIN) {
            return Entitlement.unlimited();
        }

        Plan plan = (user != null && user.getPlan() != null)
                ? user.getPlan()
                : planRepository.findById(defaultPlanCode).orElse(null);

        if (plan == null) {
            LOGGER.severe("Configured entitlements.default-plan '" + defaultPlanCode
                    + "' does not exist in the plans table — falling back to a restricted entitlement. "
                    + "This is a misconfiguration, not a normal path.");
            return Entitlement.restrictedFallback();
        }

        return toEntitlement(plan);
    }

    private Entitlement toEntitlement(Plan plan) {
        return new Entitlement(
                plan.getCode(),
                plan.getName(),
                plan.getMaxExportDpi(),
                plan.isWatermarkExports(),
                parseFeatures(plan.getFeatures()));
    }

    /** Splits the comma-separated capability list, tolerating blanks and stray whitespace. */
    private static Set<String> parseFeatures(String raw) {
        if (raw == null || raw.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(raw.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }
}
