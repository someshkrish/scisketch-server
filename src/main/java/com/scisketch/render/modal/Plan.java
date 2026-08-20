package com.scisketch.render.modal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Phase 4a — a licensing plan's limits, held as reference data so the team
 * can retune them by editing rows rather than shipping code. Keyed by a
 * readable {@code code} (FREE/PRO) rather than a UUID, matching
 * {@link IconCategory}'s slug-as-primary-key convention for reference data
 * and keeping {@code users.plan_code} legible in a psql dump.
 *
 * <p>Note this entity holds <b>limits only</b>. It deliberately says
 * nothing about who is an ADMIN — that bypass lives in exactly one branch
 * of {@code EntitlementService} and must never migrate into plan data, or
 * it stops being auditable in one place.</p>
 */
@Entity
@Table(name = "plans")
public class Plan {

    @Id
    @Column(nullable = false, updatable = false, length = 30)
    private String code;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(name = "max_export_dpi", nullable = false)
    private int maxExportDpi;

    @Column(name = "watermark_exports", nullable = false)
    private boolean watermarkExports;

    /** Comma-separated capability keys — see the migration's own note on why this isn't a column per feature. */
    @Column(nullable = false, length = 1000)
    private String features = "";

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    public Plan() {
    }

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public int getMaxExportDpi() {
        return maxExportDpi;
    }

    public void setMaxExportDpi(int maxExportDpi) {
        this.maxExportDpi = maxExportDpi;
    }

    public boolean isWatermarkExports() {
        return watermarkExports;
    }

    public void setWatermarkExports(boolean watermarkExports) {
        this.watermarkExports = watermarkExports;
    }

    public String getFeatures() {
        return features;
    }

    public void setFeatures(String features) {
        this.features = features;
    }

    public int getSortOrder() {
        return sortOrder;
    }

    public void setSortOrder(int sortOrder) {
        this.sortOrder = sortOrder;
    }
}
