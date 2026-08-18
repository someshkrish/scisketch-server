package com.scisketch.render.modal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Phase 11a -- one row per subcategory from SciSketch_Taxonomy_v1.docx §2
 * (60 total across the 14 categories -- the doc's own summary line says 58,
 * but its own master table lists 60; the table is authoritative). Seeded by
 * V4. `slug` is unique only within its `categorySlug`, not globally, so the
 * primary key is a surrogate id rather than the slug itself -- matching how
 * the doc scopes subcategories to a parent category.
 */
@Entity
@Table(name = "icon_subcategories")
public class IconSubcategory {
    @Id
    @Column(nullable = false, updatable = false, length = 36)
    private String id;

    @Column(name = "category_slug", nullable = false, length = 50)
    private String categorySlug;

    @Column(nullable = false, length = 50)
    private String slug;

    @Column(nullable = false, length = 255)
    private String name;

    @Column(name = "sort_order", nullable = false)
    private Integer sortOrder;

    public IconSubcategory() {
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getCategorySlug() {
        return categorySlug;
    }

    public void setCategorySlug(String categorySlug) {
        this.categorySlug = categorySlug;
    }

    public String getSlug() {
        return slug;
    }

    public void setSlug(String slug) {
        this.slug = slug;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public Integer getSortOrder() {
        return sortOrder;
    }

    public void setSortOrder(Integer sortOrder) {
        this.sortOrder = sortOrder;
    }
}
