package com.scisketch.render.modal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Phase 11b -- an icon's identity as a real row, superseding the
 * 2026-08-17/2026-08-18 S3-key-encoding decision (see Decisions,
 * 2026-08-18: that decision named its own trigger -- search, per-icon
 * metadata, secondary tags -- and Phase 11's taxonomy document met it).
 * One row per published icon, one-to-one with the underlying FileAsset.
 * `subcategorySlug` and `variant` are nullable: the publish form doesn't
 * require them yet at the API level (11c wires the client side up fully),
 * and a variant only applies to some icons.
 */
@Entity
@Table(name = "icons")
public class Icon {
    @Id
    @Column(nullable = false, updatable = false, length = 36)
    private String id;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "file_id", nullable = false, unique = true)
    private FileAsset file;

    @Column(name = "asset_slug", nullable = false, length = 80)
    private String assetSlug;

    @Column(name = "category_slug", nullable = false, length = 50)
    private String categorySlug;

    @Column(name = "subcategory_slug", length = 50)
    private String subcategorySlug;

    @Column(length = 80)
    private String variant;

    @Column(name = "canonical_name", nullable = false, length = 255)
    private String canonicalName;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    public Icon() {
    }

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

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public FileAsset getFile() {
        return file;
    }

    public void setFile(FileAsset file) {
        this.file = file;
    }

    public String getAssetSlug() {
        return assetSlug;
    }

    public void setAssetSlug(String assetSlug) {
        this.assetSlug = assetSlug;
    }

    public String getCategorySlug() {
        return categorySlug;
    }

    public void setCategorySlug(String categorySlug) {
        this.categorySlug = categorySlug;
    }

    public String getSubcategorySlug() {
        return subcategorySlug;
    }

    public void setSubcategorySlug(String subcategorySlug) {
        this.subcategorySlug = subcategorySlug;
    }

    public String getVariant() {
        return variant;
    }

    public void setVariant(String variant) {
        this.variant = variant;
    }

    public String getCanonicalName() {
        return canonicalName;
    }

    public void setCanonicalName(String canonicalName) {
        this.canonicalName = canonicalName;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }
}
