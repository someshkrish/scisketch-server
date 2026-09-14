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
 * One user's request to join one org, filed by submitting an
 * {@link OrgInviteCode}. Stays PENDING until an OWNER/ADMIN of that org
 * decides it — approving creates the actual {@link OrgMembership}; this row
 * itself never grants access on its own. At most one PENDING request per
 * (org, user) — enforced by a partial unique index, see the migration.
 */
@Entity
@Table(name = "org_join_requests")
public class OrgJoinRequest {
    @Id
    @Column(nullable = false, updatable = false, length = 36)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "org_id", nullable = false)
    private Organization org;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "requesting_user_id", nullable = false)
    private Users requestingUser;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "invite_code_id")
    private OrgInviteCode inviteCode;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private JoinRequestStatus status;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "decided_by_user_id")
    private Users decidedBy;

    @Column(name = "decided_at")
    private LocalDateTime decidedAt;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    public OrgJoinRequest() {
    }

    @PrePersist
    protected void onCreate() {
        if (id == null || id.isBlank()) {
            id = UUID.randomUUID().toString();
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

    public Users getRequestingUser() {
        return requestingUser;
    }

    public void setRequestingUser(Users requestingUser) {
        this.requestingUser = requestingUser;
    }

    public OrgInviteCode getInviteCode() {
        return inviteCode;
    }

    public void setInviteCode(OrgInviteCode inviteCode) {
        this.inviteCode = inviteCode;
    }

    public JoinRequestStatus getStatus() {
        return status;
    }

    public void setStatus(JoinRequestStatus status) {
        this.status = status;
    }

    public Users getDecidedBy() {
        return decidedBy;
    }

    public void setDecidedBy(Users decidedBy) {
        this.decidedBy = decidedBy;
    }

    public LocalDateTime getDecidedAt() {
        return decidedAt;
    }

    public void setDecidedAt(LocalDateTime decidedAt) {
        this.decidedAt = decidedAt;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
