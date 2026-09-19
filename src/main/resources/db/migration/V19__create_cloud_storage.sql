-- Cloud export foundations (Phase 3): one OAuth connection per (user, provider), and one
-- remembered delivery target per (sketch, user, provider, format). Provider tokens are
-- stored AES-256-GCM encrypted (never plaintext, never returned by any API). FKs cascade
-- so deleting a user or sketch can never orphan a row.
CREATE TABLE cloud_storage_connections (
    id character varying(36) PRIMARY KEY,
    user_id character varying(36) NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    provider character varying(20) NOT NULL,
    account_email character varying(255),
    access_token_enc text,
    refresh_token_enc text,
    scope character varying(1000),
    expires_at timestamp,
    created_at timestamp NOT NULL,
    updated_at timestamp NOT NULL,
    CONSTRAINT uk_cloud_conn_user_provider UNIQUE (user_id, provider)
);

CREATE TABLE cloud_export_targets (
    id character varying(36) PRIMARY KEY,
    sketch_id character varying(36) NOT NULL REFERENCES sketches(id) ON DELETE CASCADE,
    user_id character varying(36) NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    provider character varying(20) NOT NULL,
    format character varying(10) NOT NULL,
    cloud_folder_id character varying(255) NOT NULL,
    cloud_folder_name character varying(255),
    cloud_file_id character varying(255),
    cloud_file_name character varying(255),
    created_at timestamp NOT NULL,
    updated_at timestamp NOT NULL,
    CONSTRAINT uk_cloud_target_sketch_user_provider_format UNIQUE (sketch_id, user_id, provider, format)
);
