-- Cloud Export Destinations. See scisketch-server/README.md "10. Cloud Export
-- Destinations" for the narrative and ER diagram this mirrors exactly.
--
-- Google Drive / OneDrive export delivery is Spring-mediated end-to-end (root
-- CLAUDE.md convention #8) -- connections, encrypted tokens, and the remembered
-- per-format delivery target all live here; the client only picks a folder and polls.
-- Provider tokens are stored AES-256-GCM encrypted at rest and never returned by any
-- API. Both tables cascade-delete with their owning users/sketches row so neither can
-- be orphaned. Neither table is DB-linked to export_jobs -- the connection is looked up
-- by (user_id, provider) and the target by (sketch_id, user_id, provider, format) at
-- delivery time, so each stays valid independently of any particular export run.

CREATE TABLE cloud_storage_connections (
    id character varying(36) NOT NULL PRIMARY KEY,
    user_id character varying(36) NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    provider character varying(20) NOT NULL,
    account_email character varying(255), -- display-only, never the login identity
    access_token_enc text,
    refresh_token_enc text,
    scope character varying(1000),
    expires_at timestamp(6) without time zone,
    preferred_for_slides boolean NOT NULL DEFAULT false, -- at most one true per user, enforced in service
    created_at timestamp(6) without time zone NOT NULL,
    updated_at timestamp(6) without time zone NOT NULL,
    CONSTRAINT uk_cloud_conn_user_provider UNIQUE (user_id, provider)
);

-- Remembers where a given (sketch, user, provider, format) export is delivered, and the
-- delivered cloud file, so repeat exports overwrite instead of duplicating.
CREATE TABLE cloud_export_targets (
    id character varying(36) NOT NULL PRIMARY KEY,
    sketch_id character varying(36) NOT NULL REFERENCES sketches(id) ON DELETE CASCADE,
    user_id character varying(36) NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    provider character varying(20) NOT NULL,
    format character varying(10) NOT NULL,
    cloud_folder_id character varying(255) NOT NULL,
    cloud_folder_name character varying(255),
    cloud_file_id character varying(255),
    cloud_file_name character varying(255),
    created_at timestamp(6) without time zone NOT NULL,
    updated_at timestamp(6) without time zone NOT NULL,
    CONSTRAINT uk_cloud_target_sketch_user_provider_format UNIQUE (sketch_id, user_id, provider, format)
);
