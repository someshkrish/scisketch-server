package com.scisketch.render.service;

import com.scisketch.render.filter.CurrentOrgContext;
import com.scisketch.render.modal.Organization;
import com.scisketch.render.repository.OrganizationRepository;
import org.springframework.stereotype.Component;

/**
 * Resolves the caller's currently active org for the request in flight.
 * {@code SecurityFilter} resolves this exactly once per request (JWT
 * {@code activeOrgId} claim, falling back to the user's DB {@code
 * lastActiveOrgId} for sessions issued before that claim existed) and stores
 * it in {@link CurrentOrgContext}; this is just the service-layer accessor so
 * callers don't need to import the filter package directly. The {@code
 * userId} param is accepted for call-site compatibility but unused — by the
 * time any controller/service runs, resolution has already happened.
 */
@Component
public class CurrentOrgResolver {
    private final OrganizationRepository organizationRepository;

    public CurrentOrgResolver(OrganizationRepository organizationRepository) {
        this.organizationRepository = organizationRepository;
    }

    public String resolve(String userId) {
        return CurrentOrgContext.get();
    }

    /** Same resolution as {@link #resolve}, but as the actual entity -- for
     * stamping a newly-created resource's {@code org} field (Sketch, Folder,
     * Dataset, ProteinRecent...). Null under the same conditions {@link #resolve}
     * returns null (no active org this request). */
    public Organization resolveOrgEntity(String userId) {
        String orgId = resolve(userId);
        return orgId == null ? null : organizationRepository.findById(orgId).orElse(null);
    }
}
