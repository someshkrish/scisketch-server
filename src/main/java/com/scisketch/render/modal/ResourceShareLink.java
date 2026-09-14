package com.scisketch.render.modal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * A "General access" share link for one folder or sketch -- see
 * SHARING_LINKS_DESIGN.md. Unlike {@link FolderShare}/{@link SketchShare},
 * this has no target picked in advance: the {@code token} itself is the
 * credential, and resolving it (AccessControlService.resolveShareLink)
 * provisions a normal named share row for whoever redeems it, so every
 * access check afterwards goes through the same ceiling/inheritance logic
 * everyone else uses.
 *
 * <p>{@code restrictedToOrg} is null for a fully public link (anyone with the
 * token and a SciSketch account), or set for an org-scoped link ("Anyone at
 * {org} with the link") -- resolved from the creator's active org at creation
 * time, since folders/sketches have no {@code org_id} of their own (same
 * principle AccessControlService.assertSharingAllowed already uses).</p>
 */
@Entity
@Table(name = "resource_share_links")
public class ResourceShareLink {
    @Id
    @Column(nullable = false, updatable = false, length = 36)
    private String id;

    @Column(name = "resource_type", nullable = false, length = 10)
    private String resourceType;

    @Column(name = "resource_id", nullable = false, length = 36)
    private String resourceId;

    @Column(nullable = false, unique = true, length = 64)
    private String token;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private SharePermission permission;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "restricted_to_org_id")
    private Organization restrictedToOrg;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by_user_id", nullable = false)
    private Users createdBy;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "revoked_at")
    private LocalDateTime revokedAt;

    public ResourceShareLink() {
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

    public String getResourceType() {
        return resourceType;
    }

    public void setResourceType(String resourceType) {
        this.resourceType = resourceType;
    }

    public String getResourceId() {
        return resourceId;
    }

    public void setResourceId(String resourceId) {
        this.resourceId = resourceId;
    }

    public String getToken() {
        return token;
    }

    public void setToken(String token) {
        this.token = token;
    }

    public SharePermission getPermission() {
        return permission;
    }

    public void setPermission(SharePermission permission) {
        this.permission = permission;
    }

    public Organization getRestrictedToOrg() {
        return restrictedToOrg;
    }

    public void setRestrictedToOrg(Organization restrictedToOrg) {
        this.restrictedToOrg = restrictedToOrg;
    }

    public Users getCreatedBy() {
        return createdBy;
    }

    public void setCreatedBy(Users createdBy) {
        this.createdBy = createdBy;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public LocalDateTime getRevokedAt() {
        return revokedAt;
    }

    public void setRevokedAt(LocalDateTime revokedAt) {
        this.revokedAt = revokedAt;
    }
}
