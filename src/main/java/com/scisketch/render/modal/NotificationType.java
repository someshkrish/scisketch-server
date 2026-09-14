package com.scisketch.render.modal;

/** What a {@link Notification} is about. ORG_JOIN_REQUEST is actionable (has a
 * {@code relatedEntityId} pointing at an {@link OrgJoinRequest} an OWNER/ADMIN
 * can decide on); the other two are informational, sent back to the requester
 * once their request is decided. */
public enum NotificationType {
    ORG_JOIN_REQUEST,
    ORG_JOIN_APPROVED,
    ORG_JOIN_REJECTED
}
