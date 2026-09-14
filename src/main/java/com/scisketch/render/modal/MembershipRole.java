package com.scisketch.render.modal;

/** Org-scoped role on an {@link OrgMembership} — distinct from the platform-wide
 * staff concept now backed by {@link OrgStaff}. A home-org membership is always OWNER. */
public enum MembershipRole {
    OWNER,
    ADMIN,
    MEMBER
}
