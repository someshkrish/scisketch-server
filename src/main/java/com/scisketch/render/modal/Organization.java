package com.scisketch.render.modal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * A workspace. Every user has at least one (their "home" org, auto-created at
 * signup — see OrgMembership.isHomeOrg) and may belong to any number more, no
 * cap (see DOCUMENTATION.md §11). plan_name is resolved against a static plan
 * catalog, not a DB table — see PlanCatalog.
 */
@Entity
@Table(name = "organizations")
public class Organization {
    @Id
    @Column(nullable = false, updatable = false, length = 36)
    private String id;

    @Column(nullable = false, length = 255)
    private String name;

    @Column(name = "billing_email", length = 320)
    private String billingEmail;

    @Column(name = "plan_name", nullable = false, length = 30)
    private String planName = "FREE";

    // Extra seats purchased on top of whatever the org's plan already includes
    // (PlanDefinition.defaultSeats) -- NOT the org's total seat count. Callers
    // needing the effective total must add plan.defaultSeats() themselves (see
    // OrganizationController); this column alone is meaningless without that.
    @Column(name = "additional_seats", nullable = false)
    private int additionalSeats = 0;

    // SecuritySettings, per the client contract — stored as-is, not yet enforced
    // anywhere (see DOCUMENTATION.md §11's compliance-policy note).
    @Column(name = "allow_external_sharing", nullable = false)
    private boolean allowExternalSharing = true;

    @Column(name = "require_sso", nullable = false)
    private boolean requireSso = false;

    @Column(name = "restrict_exports_to_members", nullable = false)
    private boolean restrictExportsToMembers = false;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    public Organization() {
    }

    @PrePersist
    protected void onCreate() {
        if (id == null || id.isBlank()) {
            id = UUID.randomUUID().toString();
        }
        if (createdAt == null) {
            createdAt = LocalDateTime.now();
        }
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getBillingEmail() {
        return billingEmail;
    }

    public void setBillingEmail(String billingEmail) {
        this.billingEmail = billingEmail;
    }

    public String getPlanName() {
        return planName;
    }

    public void setPlanName(String planName) {
        this.planName = planName;
    }

    public int getAdditionalSeats() {
        return additionalSeats;
    }

    public void setAdditionalSeats(int additionalSeats) {
        this.additionalSeats = additionalSeats;
    }

    public boolean isAllowExternalSharing() {
        return allowExternalSharing;
    }

    public void setAllowExternalSharing(boolean allowExternalSharing) {
        this.allowExternalSharing = allowExternalSharing;
    }

    public boolean isRequireSso() {
        return requireSso;
    }

    public void setRequireSso(boolean requireSso) {
        this.requireSso = requireSso;
    }

    public boolean isRestrictExportsToMembers() {
        return restrictExportsToMembers;
    }

    public void setRestrictExportsToMembers(boolean restrictExportsToMembers) {
        this.restrictExportsToMembers = restrictExportsToMembers;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
