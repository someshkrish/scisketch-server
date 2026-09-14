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
 * A share grant on a folder, to exactly one of a user or an org (never both —
 * enforced by a DB CHECK, not just application code). Shared with a folder's
 * descendants too, via AccessControlService's ancestor walk — see that class for
 * the "highest grant wins" inheritance rule.
 *
 * <p>derivedFromShare records the specific upstream share this one was created
 * from (null if the granter was the resource owner) — the lineage graph that
 * makes cascading revocation possible later, without requiring it at grant time.
 * revokedAt is a soft delete specifically so that lineage survives a non-cascade
 * revoke of an ancestor: see AccessControlService.revoke.</p>
 */
@Entity
@Table(name = "folder_shares")
public class FolderShare {
    @Id
    @Column(nullable = false, updatable = false, length = 36)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "folder_id", nullable = false)
    private Folder folder;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "shared_with_user_id")
    private Users sharedWithUser;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "shared_with_org_id")
    private Organization sharedWithOrg;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private SharePermission permission;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "shared_by_user_id", nullable = false)
    private Users sharedBy;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "derived_from_share_id")
    private FolderShare derivedFromShare;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "revoked_at")
    private LocalDateTime revokedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "revoked_by_user_id")
    private Users revokedBy;

    public FolderShare() {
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

    public Folder getFolder() {
        return folder;
    }

    public void setFolder(Folder folder) {
        this.folder = folder;
    }

    public Users getSharedWithUser() {
        return sharedWithUser;
    }

    public void setSharedWithUser(Users sharedWithUser) {
        this.sharedWithUser = sharedWithUser;
    }

    public Organization getSharedWithOrg() {
        return sharedWithOrg;
    }

    public void setSharedWithOrg(Organization sharedWithOrg) {
        this.sharedWithOrg = sharedWithOrg;
    }

    public SharePermission getPermission() {
        return permission;
    }

    public void setPermission(SharePermission permission) {
        this.permission = permission;
    }

    public Users getSharedBy() {
        return sharedBy;
    }

    public void setSharedBy(Users sharedBy) {
        this.sharedBy = sharedBy;
    }

    public FolderShare getDerivedFromShare() {
        return derivedFromShare;
    }

    public void setDerivedFromShare(FolderShare derivedFromShare) {
        this.derivedFromShare = derivedFromShare;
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

    public Users getRevokedBy() {
        return revokedBy;
    }

    public void setRevokedBy(Users revokedBy) {
        this.revokedBy = revokedBy;
    }
}
