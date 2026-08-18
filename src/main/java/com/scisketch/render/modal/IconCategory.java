package com.scisketch.render.modal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Phase 11a -- one row per category from SciSketch_Taxonomy_v1.docx §2
 * (14 total), seeded by V4. Backend-served reference data, not user-owned --
 * the "no hardcoded data" repo rule means the client fetches this rather
 * than carrying its own copy of the category list.
 */
@Entity
@Table(name = "icon_categories")
public class IconCategory {
    @Id
    @Column(nullable = false, updatable = false, length = 50)
    private String slug;

    @Column(nullable = false, length = 255)
    private String name;

    @Column(name = "sort_order", nullable = false)
    private Integer sortOrder;

    public IconCategory() {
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
