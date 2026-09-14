package com.scisketch.render.service;

import java.util.Set;

/**
 * Phase 4a — what one caller is allowed to do, resolved fresh per request
 * by {@link EntitlementService}. Every gated call site reads this and
 * nothing else; no component is allowed to re-derive an answer from
 * {@code role} or {@code plan} itself, which is what keeps the ADMIN
 * bypass auditable in exactly one place.
 */
public record Entitlement(
        String planCode,
        String planName,
        int maxExportDpi,
        boolean watermarkExports,
        Set<String> features) {

    /** Ceiling used for unlimited callers — matches node-microservice's own Zod safety cap. */
    public static final int MAX_SUPPORTED_DPI = 600;

    /** Wildcard capability — held only by {@link #unlimited()}, never by a plan row. */
    public static final String ALL_FEATURES = "*";

    public boolean can(String featureKey) {
        return features.contains(ALL_FEATURES) || features.contains(featureKey);
    }

    /** Clamps a requested DPI to this entitlement. Never trusts the caller's value. */
    public int clampDpi(int requestedDpi) {
        if (requestedDpi <= 0) return maxExportDpi;
        return Math.min(requestedDpi, maxExportDpi);
    }

    /**
     * Org staff, per Salt's 2026-08-18 call (originally platform ADMIN, now
     * org-scoped OrgStaff — see EntitlementService): no tier ceiling, no
     * watermark, every feature. Note the plan code is reported as ADMIN rather
     * than whatever the org's actual plan is — the bypass is a property of
     * staff status, not of plan data, and the DTO should say so.
     */
    public static Entitlement unlimited() {
        return new Entitlement("ADMIN", "Admin (unrestricted)", MAX_SUPPORTED_DPI, false, Set.of(ALL_FEATURES));
    }

    /**
     * Last-resort restrictive entitlement, used only when the configured
     * default plan row cannot be found at all. That is a misconfiguration,
     * not a normal path — failing closed keeps a typo in
     * {@code entitlements.default-plan} from silently disabling all gating,
     * which is the failure mode that would go unnoticed longest.
     */
    public static Entitlement restrictedFallback() {
        return new Entitlement("UNKNOWN", "Unknown plan", 150, true, Set.of());
    }
}
