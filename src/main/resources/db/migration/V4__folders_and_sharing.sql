-- Folders & Sharing. See scisketch-server/README.md "4. Folders & Sharing" for the
-- narrative and ER diagram this mirrors exactly.
--
-- sketch_shares is NOT created here despite belonging to this domain narratively --
-- it references sketches, which doesn't exist until
-- V5__sketches_and_publishing.sql, so it's created there instead (right after
-- sketches) to keep every foreign key pointing at a table that already exists.
--
-- folder_shares/sketch_shares/resource_share_links all funnel through one
-- AccessControlService (permission ceiling, "highest grant wins" folder inheritance).
-- derived_from_share_id is a self-referencing lineage pointer used to cascade-revoke
-- shares inherited from a parent folder share; resource_share_links deliberately does
-- NOT cascade-revoke on link-off.

CREATE TABLE folders (
    id character varying(36) NOT NULL PRIMARY KEY,
    name character varying(255) NOT NULL,
    owner_user_id character varying(36) NOT NULL REFERENCES users(id),
    parent_folder_id character varying(36) REFERENCES folders(id),
    org_id character varying(36) REFERENCES organizations(id),
    created_at timestamp(6) without time zone NOT NULL,
    updated_at timestamp(6) without time zone NOT NULL
);

CREATE TABLE folder_shares (
    id character varying(36) NOT NULL PRIMARY KEY,
    folder_id character varying(36) NOT NULL REFERENCES folders(id),
    shared_with_user_id character varying(36) REFERENCES users(id),
    shared_with_org_id character varying(36) REFERENCES organizations(id),
    permission character varying(10) NOT NULL,
    shared_by_user_id character varying(36) NOT NULL REFERENCES users(id),
    derived_from_share_id character varying(36) REFERENCES folder_shares(id),
    created_at timestamp(6) without time zone NOT NULL,
    revoked_at timestamp(6) without time zone,
    revoked_by_user_id character varying(36) REFERENCES users(id),
    CONSTRAINT chk_folder_share_target CHECK (
        (shared_with_user_id IS NOT NULL) != (shared_with_org_id IS NOT NULL)
    )
);

-- Public/general-access share links -- one row per currently-active link (creating a
-- new one revokes any prior active link for the same resource, enforced in
-- AccessControlService, not a DB constraint). resource_id is polymorphic (sketches or
-- folders) and deliberately not a DB FK.
CREATE TABLE resource_share_links (
    id character varying(36) NOT NULL PRIMARY KEY,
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
