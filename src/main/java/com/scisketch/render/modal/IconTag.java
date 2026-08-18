package com.scisketch.render.modal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.util.UUID;

/**
 * Phase 11b -- a secondary category/subcategory tag on an icon (taxonomy
 * doc §4: "some assets are genuinely relevant to more than one category
 * ... built once ... a secondary tag is recorded"). One row per extra
 * tag -- an icon can carry several. This is exactly what a filename
 * cannot express, and is why the S3-key encoding scheme had to be
 * superseded (see Decisions, 2026-08-18).
 */
@Entity
@Table(name = "icon_tags")
public class IconTag {
    @Id
    @Column(nullable = false, updatable = false, length = 36)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "icon_id", nullable = false)
    private Icon icon;

    @Column(name = "category_slug", nullable = false, length = 50)
    private String categorySlug;

    @Column(name = "subcategory_slug", length = 50)
    private String subcategorySlug;

    public IconTag() {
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

    public Icon getIcon() {
        return icon;
    }

    public void setIcon(Icon icon) {
        this.icon = icon;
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
}
