package com.scisketch.render.modal;

/** What a {@link Notification} is about. ORG_JOIN_REQUEST is actionable (has a
 * {@code relatedEntityId} pointing at an {@link OrgJoinRequest} an OWNER/ADMIN
 * can decide on); the other two are informational, sent back to the requester
 * once their request is decided. */
public enum NotificationType {
    ORG_JOIN_REQUEST,
    ORG_JOIN_APPROVED,
    ORG_JOIN_REJECTED,
    /** Sent to the member themselves when an OWNER removes them — see
     * OrganizationController.removeMember. Not actionable, no relatedEntity to review. */
    ORG_MEMBER_REMOVED,
    /** Sent to every OWNER/ADMIN of the org (not the leaver) when a member leaves
     * voluntarily — see OrganizationController.leaveOrganization. Not actionable. */
    ORG_MEMBER_LEFT
}
