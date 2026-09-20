package com.scisketch.render.modal;

import jakarta.persistence.*;
import java.time.LocalDateTime;
import java.util.UUID;

/** One OAuth connection per (user, provider) — provider tokens live encrypted at rest. */
@Entity
@Table(name = "cloud_storage_connections",
        uniqueConstraints = @UniqueConstraint(columnNames = {"user_id", "provider"}))
public class CloudStorageConnection {
    @Id
    @Column(nullable = false, updatable = false, length = 36)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private Users user;

    @Column(nullable = false, length = 20)
    @Enumerated(EnumType.STRING)
    private CloudProvider provider;

    /** Display-only; the user can always disconnect, never assume it's the login identity. */
    @Column(name = "account_email", length = 255)
    private String accountEmail;

    @Column(name = "access_token_enc", columnDefinition = "text")
    private String accessTokenEnc;

    @Column(name = "refresh_token_enc", columnDefinition = "text")
    private String refreshTokenEnc;

    @Column(length = 1000)
    private String scope;

    @Column(name = "expires_at")
    private LocalDateTime expiresAt;

    // Nullable to Hibernate for the same reason as ExportJob.destination (dev ddl-auto cannot add a
    // NOT NULL column to populated tables); V21 is NOT NULL DEFAULT false and null reads as false.
    @Column(name = "preferred_for_slides")
    private Boolean preferredForSlides = false;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        if (id == null || id.isBlank()) {
            id = UUID.randomUUID().toString();
        }
        LocalDateTime now = LocalDateTime.now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public Users getUser() { return user; }
    public void setUser(Users user) { this.user = user; }

    public CloudProvider getProvider() { return provider; }
    public void setProvider(CloudProvider provider) { this.provider = provider; }

    public String getAccountEmail() { return accountEmail; }
    public void setAccountEmail(String accountEmail) { this.accountEmail = accountEmail; }

    public String getAccessTokenEnc() { return accessTokenEnc; }
    public void setAccessTokenEnc(String accessTokenEnc) { this.accessTokenEnc = accessTokenEnc; }

    public String getRefreshTokenEnc() { return refreshTokenEnc; }
    public void setRefreshTokenEnc(String refreshTokenEnc) { this.refreshTokenEnc = refreshTokenEnc; }

    public String getScope() { return scope; }
    public void setScope(String scope) { this.scope = scope; }

    public LocalDateTime getExpiresAt() { return expiresAt; }
    public void setExpiresAt(LocalDateTime expiresAt) { this.expiresAt = expiresAt; }

    public boolean isPreferredForSlides() { return Boolean.TRUE.equals(preferredForSlides); }
    public void setPreferredForSlides(boolean preferredForSlides) { this.preferredForSlides = preferredForSlides; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
}
