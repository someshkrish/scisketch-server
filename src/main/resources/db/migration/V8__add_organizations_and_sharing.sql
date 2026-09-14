-- Organizations, unlimited membership, org-scoped staff (replacing platform-wide
-- UserRole.ADMIN), folder nesting, and folder/sketch sharing with a permission
-- ceiling + lineage-tracked cascading revocation. See DOCUMENTATION.md §11 and the
-- access-provisioning design artifact for the full rationale.

CREATE TABLE organizations (
    id character varying(36) PRIMARY KEY,
    name character varying(255) NOT NULL,
    billing_email character varying(320),
    plan_name character varying(30) NOT NULL DEFAULT 'FREE',
    seats_total integer NOT NULL DEFAULT 1,
    allow_external_sharing boolean NOT NULL DEFAULT true,
    require_sso boolean NOT NULL DEFAULT false,
    restrict_exports_to_members boolean NOT NULL DEFAULT false,
    created_at timestamp(6) without time zone NOT NULL
);

-- No cap on memberships per user (decided, then reversed from an earlier "at most
-- 2" draft after review — see DOCUMENTATION.md §11). is_home_org identifies the
-- org auto-created at signup: descriptive only, never deletable, always OWNER.
CREATE TABLE org_memberships (
    id character varying(36) PRIMARY KEY,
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

-- Replaces UserRole.ADMIN's platform-wide licensing/admin-panel bypass. Staff
-- status is scoped to one org, resolved against the caller's active org per
-- request -- not a global superadmin flag anymore.
CREATE TABLE org_staff (
    id character varying(36) PRIMARY KEY,
    org_id character varying(36) NOT NULL REFERENCES organizations(id),
    user_id character varying(36) NOT NULL REFERENCES users(id),
    granted_by_user_id character varying(36) NOT NULL REFERENCES users(id),
    granted_at timestamp(6) without time zone NOT NULL,
    CONSTRAINT uk_org_staff_org_user UNIQUE (org_id, user_id)
);

CREATE TABLE folder_shares (
    id character varying(36) PRIMARY KEY,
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

CREATE TABLE sketch_shares (
    id character varying(36) PRIMARY KEY,
    sketch_id character varying(36) NOT NULL REFERENCES sketches(id),
    shared_with_user_id character varying(36) REFERENCES users(id),
    shared_with_org_id character varying(36) REFERENCES organizations(id),
    permission character varying(10) NOT NULL,
    shared_by_user_id character varying(36) NOT NULL REFERENCES users(id),
    derived_from_share_id character varying(36) REFERENCES sketch_shares(id),
    created_at timestamp(6) without time zone NOT NULL,
    revoked_at timestamp(6) without time zone,
    revoked_by_user_id character varying(36) REFERENCES users(id),
    CONSTRAINT chk_sketch_share_target CHECK (
        (shared_with_user_id IS NOT NULL) != (shared_with_org_id IS NOT NULL)
    )
);

-- Folders were flat until now -- nullable so every existing row stays root-level.
ALTER TABLE folders ADD COLUMN parent_folder_id character varying(36) REFERENCES folders(id);

-- UX default for the workspace picker's next pre-selection -- never the
-- security-relevant source of truth for "what org is this request running as"
-- (that's the activeOrgId session/JWT claim, resolved per request).
ALTER TABLE users ADD COLUMN last_active_org_id character varying(36) REFERENCES organizations(id);

-- Platform-wide role and per-user plan are both superseded: role by org_staff
-- (scoped, see above), plan by organizations.plan_name + a static plan catalog
-- (no more plans table / per-user assignment).
ALTER TABLE users DROP COLUMN role;
ALTER TABLE users DROP COLUMN plan_code;
DROP TABLE plans;
