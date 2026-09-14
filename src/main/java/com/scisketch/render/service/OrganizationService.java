package com.scisketch.render.service;

import com.scisketch.render.modal.MembershipRole;
import com.scisketch.render.modal.MembershipStatus;
import com.scisketch.render.modal.OrgMembership;
import com.scisketch.render.modal.Organization;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.OrgMembershipRepository;
import com.scisketch.render.repository.OrganizationRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;

@Service
public class OrganizationService {
    private final OrganizationRepository organizationRepository;
    private final OrgMembershipRepository orgMembershipRepository;
    private final PlanCatalog planCatalog;

    public OrganizationService(OrganizationRepository organizationRepository,
            OrgMembershipRepository orgMembershipRepository,
            PlanCatalog planCatalog) {
        this.organizationRepository = organizationRepository;
        this.orgMembershipRepository = orgMembershipRepository;
        this.planCatalog = planCatalog;
    }

    /**
     * Every user gets exactly one home org, created here and never again — see
     * DOCUMENTATION.md §11 ("signup always yields an org, no individual-account
     * type"). Sets the new org as the user's active org on the given (in-memory)
     * Users instance; the caller is responsible for persisting it afterward.
     */
    public Organization createHomeOrgFor(Users user) {
        Organization org = new Organization();
        org.setName(user.getDisplayName() + "'s Workspace");
        org.setPlanName("FREE");
        org = organizationRepository.save(org);

        OrgMembership membership = new OrgMembership();
        membership.setOrg(org);
        membership.setUser(user);
        membership.setHomeOrg(true);
        membership.setRole(MembershipRole.OWNER);
        membership.setStatus(MembershipStatus.ACTIVE);
        membership.setJoinedAt(LocalDateTime.now());
        orgMembershipRepository.save(membership);

        user.setLastActiveOrg(org);
        return org;
    }

    /** OWNER or ADMIN only — shared by {@link com.scisketch.render.controller.v1.OrganizationController}
     * and {@link InvitationService}: "the organization" (its settings, plan, member
     * list, and invitations) simply isn't visible to a plain MEMBER, only to
     * whoever manages it. */
    public OrgMembership requireManagerMembership(String userId, String orgId) {
        OrgMembership membership = orgMembershipRepository.findByOrg_IdAndUser_Id(orgId, userId)
                .filter(m -> m.getStatus() == MembershipStatus.ACTIVE)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Not a member of this organization"));
        if (membership.getRole() == MembershipRole.MEMBER) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Requires organization admin or owner access");
        }
        return membership;
    }

    /** seatsTotal is always plan.defaultSeats() + org.getAdditionalSeats() -- never
     * the raw column alone. Shared with {@link InvitationService}, which needs it
     * to cap an invite code's allocation at the org's actually available seats. */
    public int effectiveSeatsTotal(Organization org) {
        var plan = planCatalog.find(org.getPlanName())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Unknown plan"));
        return plan.defaultSeats() + org.getAdditionalSeats();
    }

    public long seatsUsed(String orgId) {
        return orgMembershipRepository.countByOrg_IdAndStatus(orgId, MembershipStatus.ACTIVE);
    }

    /** Any role, unlike {@link #requireManagerMembership} — for actions any
     * plain MEMBER should be able to do too (e.g. searching teammates to share
     * a file with), as opposed to managing the org itself. */
    public OrgMembership requireActiveMembership(String userId, String orgId) {
        return orgMembershipRepository.findByOrg_IdAndUser_Id(orgId, userId)
                .filter(m -> m.getStatus() == MembershipStatus.ACTIVE)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Not a member of this organization"));
    }

    private static final int MAX_MEMBER_SEARCH_QUERY_LENGTH = 100;
    private static final int MAX_MEMBER_SEARCH_PAGE_SIZE = 25;

    /** Backs the share dialog's "add people from {org}" picker — deliberately a
     * MEMBER-level action (unlike {@code GET .../members}, which is manager-only),
     * since sharing a file isn't an org-management action. Returns only
     * {@code id}/{@code name}/{@code email} — see {@link com.scisketch.render.controller.v1.OrganizationController}
     * for the DTO mapping.
     *
     * <p>{@code query} is treated as a literal substring, not a SQL LIKE pattern:
     * {@code %}/{@code _}/{@code \} are escaped before being wrapped in wildcards,
     * so someone searching an email containing a literal underscore (common) gets
     * an exact substring match instead of "_" silently matching any character.
     * JPQL parameter binding already rules out SQL injection on its own; this is
     * a separate, unrelated correctness step for the LIKE operator specifically.</p> */
    public Page<OrgMembership> searchActiveMembers(String orgId, String callerId, String query, int page, int size) {
        requireActiveMembership(callerId, orgId);

        String trimmed = query == null ? null : query.trim();
        if (trimmed != null && trimmed.length() > MAX_MEMBER_SEARCH_QUERY_LENGTH) {
            trimmed = trimmed.substring(0, MAX_MEMBER_SEARCH_QUERY_LENGTH);
        }
        String likePattern = (trimmed == null || trimmed.isEmpty())
                ? null
                : "%" + escapeLikeMetacharacters(trimmed.toLowerCase()) + "%";

        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), MAX_MEMBER_SEARCH_PAGE_SIZE);

        return orgMembershipRepository.searchActiveMembers(orgId, callerId, likePattern, PageRequest.of(safePage, safeSize));
    }

    /** Escapes the three characters that are special to SQL LIKE (not to be
     * confused with JPQL parameter binding, which already prevents SQL
     * injection on its own) — order matters: the escape character itself must
     * be doubled first, or escaping "%"/"_" afterward would double-escape. */
    private static String escapeLikeMetacharacters(String input) {
        return input
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }
}
