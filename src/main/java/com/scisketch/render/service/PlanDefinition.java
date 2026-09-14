package com.scisketch.render.service;

import java.util.Set;

/**
 * One plan tier's limits/features/pricing, loaded from {@code plans.json} by
 * {@link PlanCatalog}. Replaces the old {@code plans} DB table + {@code Plan}
 * entity — see DOCUMENTATION.md §11 for why (no migration needed to add/change
 * a plan, at the cost of needing a deploy instead of a row edit).
 *
 * <p>{@code priceMonthly}/{@code priceAnnual} are placeholders (0) — there is no
 * billing system anywhere in this codebase yet. Not fabricated to look like real
 * pricing; wire up real values once billing exists.</p>
 */
public record PlanDefinition(
        String code,
        String name,
        int maxExportDpi,
        boolean watermarkExports,
        Set<String> features,
        double priceMonthly,
        double priceAnnual,
        double storageQuotaGb,
        int defaultSeats) {

    public boolean can(String featureKey) {
        return features.contains(featureKey);
    }
}
