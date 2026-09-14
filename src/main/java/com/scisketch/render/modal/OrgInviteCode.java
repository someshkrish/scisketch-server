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
 * A 6-character code an org's OWNER/ADMIN generates so a prospective member can
 * request to join without an email invite (no mail integration yet). Only one
 * active code exists per org at a time — generating a new one revokes the
 * previous. The code only ever creates a {@link OrgJoinRequest}; it never
 * grants membership directly, so its short length (low entropy) is an
 * accepted tradeoff — see DOCUMENTATION.md §11. {@code codeHash} is a SHA-256
 * digest used for the O(1) submit-time lookup; {@code codeEncoded} is the same
 * code as base64 (reversible, not a secret) so it can be redisplayed to an
 * OWNER/ADMIN after generation, not just at the instant it was created.
 *
 * <p>{@code allocation} is the max number of people who can ultimately join
 * through this code — capped at the org's available seats when generated
 * (see {@code InvitationService.generateCode}), and reserved against the
 * org's seat count from the moment the code exists, not just once someone
 * redeems it (see {@code InvitationService.reservedSeats}).</p>
 */
@Entity
@Table(name = "org_invite_codes")
public class OrgInviteCode {
    @Id
    @Column(nullable = false, updatable = false, length = 36)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "org_id", nullable = false)
    private Organization org;

    @Column(name = "code_hash", nullable = false, length = 64)
    private String codeHash;

    @Column(name = "code_encoded", nullable = false, length = 16)
    private String codeEncoded;

    @Column(nullable = false)
    private int allocation;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by_user_id", nullable = false)
    private Users createdBy;

    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    @Column(name = "revoked_at")
    private LocalDateTime revokedAt;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    public OrgInviteCode() {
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

    public String getCodeHash() {
        return codeHash;
    }

    public void setCodeHash(String codeHash) {
        this.codeHash = codeHash;
    }

    public String getCodeEncoded() {
        return codeEncoded;
    }

    public void setCodeEncoded(String codeEncoded) {
        this.codeEncoded = codeEncoded;
    }

    public int getAllocation() {
        return allocation;
    }

    public void setAllocation(int allocation) {
        this.allocation = allocation;
    }

    public Users getCreatedBy() {
        return createdBy;
    }

    public void setCreatedBy(Users createdBy) {
        this.createdBy = createdBy;
    }

    public LocalDateTime getExpiresAt() {
        return expiresAt;
    }

    public void setExpiresAt(LocalDateTime expiresAt) {
        this.expiresAt = expiresAt;
    }

    public LocalDateTime getRevokedAt() {
        return revokedAt;
    }

    public void setRevokedAt(LocalDateTime revokedAt) {
        this.revokedAt = revokedAt;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
