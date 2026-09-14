package com.scisketch.render.service;

import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.OrgStaffRepository;
import com.scisketch.render.repository.OrganizationRepository;
import org.springframework.stereotype.Service;

import java.util.logging.Logger;

/**
 * Phase 4a — <b>the</b> place an entitlement is decided. Every gated call
 * site (export DPI, watermarking, feature gates) resolves through here and
 * reads the resulting {@link Entitlement}; none of them re-derives an
 * answer from staff status or plan on its own.
 *
 * <p><b>Why that matters, and Salt's instruction behind it (2026-08-18):</b>
 * the bypass is one branch at the top of {@link #resolve} — not an
 * {@code if (admin)} sprinkled through each gated path. Scattered bypasses
 * are how one gets missed and a staff member hits a paywall mid-demo, and they
 * make "is staff actually unrestricted everywhere?" unanswerable without
 * reading every call site.</p>
 *
 * <p>Re-keyed from the old platform-wide {@code UserRole.ADMIN} to org-scoped
 * {@link com.scisketch.render.modal.OrgStaff}: the bypass now applies only
 * while the caller's active org has them marked staff, not everywhere. Plan
 * resolution moved from a per-user {@code Plan} FK to the active org's
 * {@code planName}, looked up in the static {@link PlanCatalog} — see
 * DOCUMENTATION.md §11.</p>
 *
 * <p>Resolution is per-request and never cached into the JWT or
 * {@code AuthProfile}. Phase 2 and Phase 5b both proved live that a role/staff
 * change takes effect on the very next request with no re-login; minting
 * entitlements at login would quietly regress that for plan changes.</p>
 */
@Service
public class EntitlementService {

    private static final Logger LOGGER = Logger.getLogger(EntitlementService.class.getName());

    private final OrgStaffRepository orgStaffRepository;
    private final OrganizationRepository organizationRepository;
    private final PlanCatalog planCatalog;

    public EntitlementService(OrgStaffRepository orgStaffRepository, OrganizationRepository organizationRepository,
            PlanCatalog planCatalog) {
        this.orgStaffRepository = orgStaffRepository;
        this.organizationRepository = organizationRepository;
        this.planCatalog = planCatalog;
    }

    public Entitlement resolve(Users user, String activeOrgId) {
        // ── THE STAFF BYPASS. Exactly one branch, deliberately. ──────────
        // Salt, 2026-08-18: "In admin mode the licence check is bypassed and
        // every tool is available." Scoped to the caller's active org now — a
        // staff member of Org A sitting on Org B's context is NOT bypassed.
        if (user != null && activeOrgId != null
                && orgStaffRepository.existsByOrg_IdAndUser_Id(activeOrgId, user.getId())) {
            return Entitlement.unlimited();
        }

        String planCode = organizationRepository.findById(activeOrgId != null ? activeOrgId : "")
                .map(org -> org.getPlanName())
                .orElse("FREE");

        return planCatalog.find(planCode)
                .map(this::toEntitlement)
                .orElseGet(() -> {
                    LOGGER.severe("Plan code '" + planCode
                            + "' does not exist in plans.json — falling back to a restricted entitlement. "
                            + "This is a misconfiguration, not a normal path.");
                    return Entitlement.restrictedFallback();
                });
    }

    private Entitlement toEntitlement(PlanDefinition plan) {
        return new Entitlement(
                plan.code(),
                plan.name(),
                plan.maxExportDpi(),
                plan.watermarkExports(),
                plan.features());
    }
}
