-- Identity & Auth. See scisketch-server/README.md "1. Identity & Auth" for the
-- narrative and ER diagram this mirrors exactly.
--
-- users.last_active_org_id (-> organizations) and users.avatar_file_id (-> files) are
-- added later, in V2__organizations_and_membership.sql and V3__storage.sql respectively,
-- once those tables exist -- both are nullable so adding them there doesn't require any
-- backfill.

CREATE TABLE users (
    id character varying(36) NOT NULL PRIMARY KEY,
    email character varying(320) NOT NULL,
    display_name character varying(120) NOT NULL,
    profile_image_url character varying(255),
    title character varying(255),
    institution character varying(255),
    created_at timestamp(6) without time zone NOT NULL,
    updated_at timestamp(6) without time zone NOT NULL,
    last_login_at timestamp(6) without time zone,
    CONSTRAINT uk_users_email UNIQUE (email)
);

-- Optional 1:1 -- only present for MANUAL-provider accounts.
CREATE TABLE password_credentials (
    user_id character varying(36) NOT NULL PRIMARY KEY REFERENCES users(id),
    password_hash character varying(120) NOT NULL,
    created_at timestamp(6) without time zone NOT NULL,
    updated_at timestamp(6) without time zone NOT NULL
);

CREATE TABLE user_identities (
    id character varying(36) NOT NULL PRIMARY KEY,
    user_id character varying(36) NOT NULL REFERENCES users(id),
    provider character varying(20) NOT NULL,
    provider_user_id character varying(255) NOT NULL,
    provider_email character varying(320),
    created_at timestamp(6) without time zone NOT NULL,
    updated_at timestamp(6) without time zone NOT NULL,
    last_login_at timestamp(6) without time zone,
    CONSTRAINT uk_user_identities_provider_subject UNIQUE (provider, provider_user_id),
    CONSTRAINT user_identities_provider_check CHECK (
        (provider)::text = ANY ((ARRAY['MANUAL', 'GOOGLE', 'MICROSOFT'])::character varying[]::text[])
    )
);

-- Split out of users (shared-PK 1:1, same shape as password_credentials) so this
-- high-churn write -- every logout bumps it -- never touches the users row itself.
-- A global "kill every token this user holds" counter, distinct from the per-token
-- revoked_tokens blocklist below.
CREATE TABLE user_session_state (
    user_id character varying(36) NOT NULL PRIMARY KEY REFERENCES users(id),
    session_version integer NOT NULL DEFAULT 0
);

-- A pure blocklist: only ever gets a row for a token that's explicitly revoked before
-- its natural expiry (e.g. on workspace switch). id is the JWT's own jti claim, not a FK.
CREATE TABLE revoked_tokens (
    id character varying(36) NOT NULL PRIMARY KEY,
    revoked_at timestamp(6) without time zone NOT NULL,
    expires_at timestamp(6) without time zone NOT NULL
);

-- One row per user who has ever set a preference -- created lazily on first save, not
-- at account creation. language is Language's numeric code (1=ENGLISH, 2=TAMIL,
-- 3=HINDI), kept in sync with the client's SUPPORTED_LOCALES ordering, not a BCP-47
-- string.
CREATE TABLE user_preferences (
    user_id character varying(36) NOT NULL PRIMARY KEY REFERENCES users(id),
    language integer NOT NULL
);
