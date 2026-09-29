-- Organizations & Membership. See scisketch-server/README.md "2. Organizations &
-- Membership" for the narrative and ER diagram this mirrors exactly.
--
-- org_staff replaces a platform-wide admin role -- staff status is scoped to one org
-- (gates the admin panel and licensing bypass only for that org's active session), not
-- global.

CREATE TABLE organizations (
    id character varying(36) NOT NULL PRIMARY KEY,
    name character varying(255) NOT NULL,
    billing_email character varying(320),
    plan_name character varying(30) NOT NULL DEFAULT 'FREE',
    additional_seats integer NOT NULL DEFAULT 0,
    allow_external_sharing boolean NOT NULL DEFAULT true,
    require_sso boolean NOT NULL DEFAULT false,
    restrict_exports_to_members boolean NOT NULL DEFAULT false,
    created_at timestamp(6) without time zone NOT NULL
);

-- No cap on memberships per user. is_home_org identifies the org auto-created at
-- signup: descriptive only, never deletable, always OWNER.
CREATE TABLE org_memberships (
    id character varying(36) NOT NULL PRIMARY KEY,
    org_id character varying(36) NOT NULL REFERENCES organizations(id),
    user_id character varying(36) NOT NULL REFERENCES users(id),
    is_home_org boolean NOT NULL DEFAULT false,
    role character varying(20) NOT NULL,
    status character varying(20) NOT NULL,
    invited_by_user_id character varying(36) REFERENCES users(id),
    joined_at timestamp(6) without time zone,
    removed_at timestamp(6) without time zone,
    CONSTRAINT uk_org_memberships_org_user UNIQUE (org_id, user_id),
    CONSTRAINT chk_home_org_is_owner CHECK (NOT is_home_org OR role = 'OWNER')
);

CREATE TABLE org_staff (
    id character varying(36) NOT NULL PRIMARY KEY,
    org_id character varying(36) NOT NULL REFERENCES organizations(id),
    user_id character varying(36) NOT NULL REFERENCES users(id),
    granted_by_user_id character varying(36) NOT NULL REFERENCES users(id),
    granted_at timestamp(6) without time zone NOT NULL,
    CONSTRAINT uk_org_staff_org_user UNIQUE (org_id, user_id)
);

CREATE TABLE org_invite_codes (
    id character varying(36) NOT NULL PRIMARY KEY,
    org_id character varying(36) NOT NULL REFERENCES organizations(id),
    code_hash character varying(64) NOT NULL,
    code_encoded character varying(16) NOT NULL DEFAULT '',
    allocation integer NOT NULL DEFAULT 1,
    created_by_user_id character varying(36) NOT NULL REFERENCES users(id),
    expires_at timestamp(6) without time zone NOT NULL,
    revoked_at timestamp(6) without time zone,
    created_at timestamp(6) without time zone NOT NULL
);
CREATE INDEX idx_invite_codes_code_hash ON org_invite_codes(code_hash) WHERE revoked_at IS NULL;

CREATE TABLE org_join_requests (
    id character varying(36) NOT NULL PRIMARY KEY,
    org_id character varying(36) NOT NULL REFERENCES organizations(id),
    requesting_user_id character varying(36) NOT NULL REFERENCES users(id),
    invite_code_id character varying(36) REFERENCES org_invite_codes(id),
    status character varying(20) NOT NULL,
    decided_by_user_id character varying(36) REFERENCES users(id),
    decided_at timestamp(6) without time zone,
    created_at timestamp(6) without time zone NOT NULL
);

-- At most one PENDING request per (org, user) -- a partial index rather than a
-- table-level UNIQUE so historical APPROVED/REJECTED rows for the same pair (e.g.
-- re-requesting after a rejection) are never blocked.
CREATE UNIQUE INDEX uk_one_pending_join_request
    ON org_join_requests(org_id, requesting_user_id)
    WHERE status = 'PENDING';

-- params is a small JSON object of interpolation values, snapshotted at creation; the
-- client resolves display text via i18n using type as the key -- see Notification.java.
CREATE TABLE notifications (
    id character varying(36) NOT NULL PRIMARY KEY,
    recipient_user_id character varying(36) NOT NULL REFERENCES users(id),
    type character varying(40) NOT NULL,
    params text NOT NULL,
    related_org_id character varying(36) REFERENCES organizations(id),
    related_entity_type character varying(30),
    related_entity_id character varying(36),
    created_at timestamp(6) without time zone NOT NULL,
    read_at timestamp(6) without time zone,
    resolved_at timestamp(6) without time zone,
    CONSTRAINT notifications_type_check CHECK (
        (type)::text = ANY ((ARRAY[
            'ORG_JOIN_REQUEST', 'ORG_JOIN_APPROVED', 'ORG_JOIN_REJECTED',
            'ORG_MEMBER_REMOVED', 'ORG_MEMBER_LEFT'
        ])::character varying[]::text[])
    )
);
CREATE INDEX idx_notifications_recipient_feed ON notifications(recipient_user_id, created_at DESC);
CREATE INDEX idx_notifications_related_entity ON notifications(related_entity_type, related_entity_id);

-- UX default for the workspace picker's next pre-selection only -- never the
-- security-relevant source of truth for "what org is this request running as".
ALTER TABLE users ADD COLUMN last_active_org_id character varying(36) REFERENCES organizations(id);
