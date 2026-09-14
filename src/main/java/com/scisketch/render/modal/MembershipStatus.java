package com.scisketch.render.modal;

/** Lifecycle of one {@link OrgMembership}. REQUESTED = the user asked to join and
 * is awaiting approval; INVITED = the org invited them and they haven't accepted
 * yet; both converge to ACTIVE. A home-org membership is created ACTIVE directly,
 * never REQUESTED/INVITED. */
public enum MembershipStatus {
    REQUESTED,
    INVITED,
    ACTIVE,
    SUSPENDED,
    REMOVED
}
