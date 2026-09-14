-- Org join-code invitations and a per-user notification inbox. See
-- DOCUMENTATION.md §11 for the design rationale (why a 6-digit code is safe
-- here despite low entropy: it only ever files an approval-gated join
-- request, never grants membership directly).

CREATE TABLE org_invite_codes (
    id character varying(36) PRIMARY KEY,
    org_id character varying(36) NOT NULL REFERENCES organizations(id),
    code_hash character varying(64) NOT NULL,
    created_by_user_id character varying(36) NOT NULL REFERENCES users(id),
    expires_at timestamp(6) without time zone NOT NULL,
    revoked_at timestamp(6) without time zone,
    created_at timestamp(6) without time zone NOT NULL
);
CREATE INDEX idx_invite_codes_code_hash ON org_invite_codes(code_hash) WHERE revoked_at IS NULL;

CREATE TABLE org_join_requests (
    id character varying(36) PRIMARY KEY,
    org_id character varying(36) NOT NULL REFERENCES organizations(id),
    requesting_user_id character varying(36) NOT NULL REFERENCES users(id),
    invite_code_id character varying(36) REFERENCES org_invite_codes(id),
    status character varying(20) NOT NULL,
    decided_by_user_id character varying(36) REFERENCES users(id),
    decided_at timestamp(6) without time zone,
    created_at timestamp(6) without time zone NOT NULL
);

-- At most one PENDING request per (org, user) -- a partial index rather than a
-- table-level UNIQUE so historical APPROVED/REJECTED rows for the same pair
-- (e.g. re-requesting after a rejection) are never blocked.
CREATE UNIQUE INDEX uk_one_pending_join_request
    ON org_join_requests(org_id, requesting_user_id)
    WHERE status = 'PENDING';

CREATE TABLE notifications (
    id character varying(36) PRIMARY KEY,
    recipient_user_id character varying(36) NOT NULL REFERENCES users(id),
    type character varying(40) NOT NULL,
    message character varying(500) NOT NULL,
    related_org_id character varying(36) REFERENCES organizations(id),
    related_entity_type character varying(30),
    related_entity_id character varying(36),
    created_at timestamp(6) without time zone NOT NULL,
    read_at timestamp(6) without time zone,
    resolved_at timestamp(6) without time zone
);
CREATE INDEX idx_notifications_recipient_feed ON notifications(recipient_user_id, created_at DESC);
CREATE INDEX idx_notifications_related_entity ON notifications(related_entity_type, related_entity_id);
