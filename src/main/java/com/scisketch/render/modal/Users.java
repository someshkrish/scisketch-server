package com.scisketch.render.modal;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;
import jakarta.persistence.PrePersist;
import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

@Entity
@Table(name = "users", uniqueConstraints = {
        @UniqueConstraint(name = "uk_users_email", columnNames = "email")
})
public class Users {
    @Id
    @Column(nullable = false, updatable = false, length = 36)
    private String id;

    @Column(nullable = false, length = 320)
    private String email;

    @Column(name = "display_name", nullable = false, length = 120)
    private String displayName;

    @Column(name = "profile_image_url")
    private String profileImageUrl;

    // A custom-uploaded photo, tracked like Sketch.thumbnailFile -- takes precedence over
    // profileImageUrl (the OAuth-provided fallback) once set. See AuthService.uploadAvatar.
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "avatar_file_id")
    private FileAsset avatarFile;

    // UX default for the workspace picker's next pre-selection only -- never the
    // security-relevant source of truth for "what org is this request running
    // as" (that's the activeOrgId session/JWT claim, see CurrentOrgResolver).
    // Platform-wide role and per-user plan (both formerly here) are superseded
    // by org-scoped OrgStaff and Organization.planName respectively.
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "last_active_org_id")
    private Organization lastActiveOrg;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @Column(name = "last_login_at")
    private LocalDateTime lastLoginAt;

    @Column(name = "title", length = 255)
    private String title;

    @Column(name = "institution", length = 255)
    private String institution;

    @JsonIgnore
    @OneToOne(mappedBy = "user", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    private Password passwordCredential;

    @JsonIgnore
    @OneToMany(mappedBy = "user", cascade = CascadeType.ALL, orphanRemoval = true)
    private Set<UserIdentity> identities = new HashSet<>();

    public Users() {
    }

    @PrePersist
    protected void onCreate() {
        if (id == null || id.isBlank()) {
            id = UUID.randomUUID().toString();
        }
        email = normalizeEmail(email);
        LocalDateTime now = LocalDateTime.now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    protected void onUpdate() {
        email = normalizeEmail(email);
        updatedAt = LocalDateTime.now();
    }

    private String normalizeEmail(String value) {
        return value == null ? null : value.trim().toLowerCase();
    }

    public void addIdentity(UserIdentity identity) {
        identities.add(identity);
        identity.setUser(this);
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = normalizeEmail(email);
    }

    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    public String getProfileImageUrl() {
        return profileImageUrl;
    }

    public void setProfileImageUrl(String profileImageUrl) {
        this.profileImageUrl = profileImageUrl;
    }

    public FileAsset getAvatarFile() {
        return avatarFile;
    }

    public void setAvatarFile(FileAsset avatarFile) {
        this.avatarFile = avatarFile;
    }

    public Organization getLastActiveOrg() {
        return lastActiveOrg;
    }

    public void setLastActiveOrg(Organization lastActiveOrg) {
        this.lastActiveOrg = lastActiveOrg;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }

    public LocalDateTime getLastLoginAt() {
        return lastLoginAt;
    }

    public void setLastLoginAt(LocalDateTime lastLoginAt) {
        this.lastLoginAt = lastLoginAt;
    }

    public Password getPasswordCredential() {
        return passwordCredential;
    }

    public void setPasswordCredential(Password passwordCredential) {
        this.passwordCredential = passwordCredential;
    }

    public Set<UserIdentity> getIdentities() {
        return identities;
    }

    public void setIdentities(Set<UserIdentity> identities) {
        this.identities = identities;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getInstitution() {
        return institution;
    }

    public void setInstitution(String institution) {
        this.institution = institution;
    }
}
