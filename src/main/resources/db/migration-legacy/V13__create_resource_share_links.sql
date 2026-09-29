-- Public/general-access share links -- see SHARING_LINKS_DESIGN.md. One row per
-- currently-active link (creating a new one revokes any prior active link for the
-- same resource, enforced in AccessControlService, not a DB constraint).
CREATE TABLE resource_share_links (
    id character varying(36) PRIMARY KEY,
    resource_type character varying(10) NOT NULL,
    resource_id character varying(36) NOT NULL,
    token character varying(64) NOT NULL UNIQUE,
    permission character varying(10) NOT NULL,
    restricted_to_org_id character varying(36) REFERENCES organizations(id),
    created_by_user_id character varying(36) NOT NULL REFERENCES users(id),
    created_at timestamp(6) without time zone NOT NULL,
    revoked_at timestamp(6) without time zone
);

CREATE INDEX idx_share_links_resource ON resource_share_links(resource_type, resource_id) WHERE revoked_at IS NULL;
