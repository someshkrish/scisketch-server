-- Storage. See scisketch-server/README.md "3. Storage" for the narrative and ER
-- diagram this mirrors exactly.
--
-- files is the single centralized object-storage ledger (FileAsset entity, root
-- CLAUDE.md convention #5) -- every other domain points into it by fileId instead of
-- keeping a raw S3 key on its own row. org_id is nullable: stamped once at creation
-- from the caller's active workspace, not on every row (some files predate
-- workspace-scoping entirely).

CREATE TABLE files (
    id character varying(36) NOT NULL PRIMARY KEY,
    user_id character varying(36) NOT NULL REFERENCES users(id),
    org_id character varying(36) REFERENCES organizations(id),
    category character varying(30) NOT NULL,
    bucket character varying(100) NOT NULL,
    path character varying(1000) NOT NULL,
    size_mb double precision NOT NULL,
    content_type character varying(100),
    is_public boolean NOT NULL,
    created_at timestamp(6) without time zone NOT NULL,
    updated_at timestamp(6) without time zone NOT NULL,
    CONSTRAINT files_category_check CHECK (
        (category)::text = ANY ((ARRAY[
            'SKETCH', 'DATASET', 'GRAPH', 'PROTEIN', 'PUBLISHED_TEMPLATE',
            'UPLOAD', 'EXPORT', 'ICON', 'SYSTEM_USAGE'
        ])::character varying[]::text[])
    )
);

-- A user-uploaded profile photo, tracked like every other owned file -- takes
-- precedence over profile_image_url (the OAuth-provided fallback) once set.
ALTER TABLE users ADD COLUMN avatar_file_id character varying(36) REFERENCES files(id);
