package com.scisketch.render.modal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Marks a user as staff for one specific org — replaces the old platform-wide
 * {@code UserRole.ADMIN}. Staff status is scoped to an org, not global: it gates
 * the legacy admin panel (SecurityFilter grants ROLE_ADMIN only when the caller
 * has an OrgStaff row for their currently active org) and the licensing bypass in
 * EntitlementService. Promotion is itself scoped — see AdminUsersController,
 * which only allows promoting members already in the promoter's own active org.
 */
@Entity
@Table(name = "org_staff")
public class OrgStaff {
    @Id
    @Column(nullable = false, updatable = false, length = 36)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "org_id", nullable = false)
    private Organization org;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private Users user;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "granted_by_user_id", nullable = false)
    private Users grantedBy;

    @Column(name = "granted_at", nullable = false)
    private LocalDateTime grantedAt;

    public OrgStaff() {
    }

    @PrePersist
    protected void onCreate() {
        if (id == null || id.isBlank()) {
            id = UUID.randomUUID().toString();
        }
        if (grantedAt == null) {
            grantedAt = LocalDateTime.now();
        }
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public Organization getOrg() {
        return org;
    }

    public void setOrg(Organization org) {
        this.org = org;
    }

    public Users getUser() {
        return user;
    }

    public void setUser(Users user) {
        this.user = user;
    }

    public Users getGrantedBy() {
        return grantedBy;
    }

    public void setGrantedBy(Users grantedBy) {
        this.grantedBy = grantedBy;
    }

    public LocalDateTime getGrantedAt() {
        return grantedAt;
    }

    public void setGrantedAt(LocalDateTime grantedAt) {
        this.grantedAt = grantedAt;
    }
}
