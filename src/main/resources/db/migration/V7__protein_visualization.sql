-- Protein Visualization. See scisketch-server/README.md "7. Protein Visualization" for
-- the narrative and ER diagram this mirrors exactly.

CREATE TABLE protein_recent (
    id character varying(36) NOT NULL PRIMARY KEY,
    user_id character varying(36) NOT NULL REFERENCES users(id),
    pdb_id character varying(255) NOT NULL,
    title character varying(500),
    pdb_description character varying(2000),
    source_type character varying(255) NOT NULL,
    status character varying(255) NOT NULL,
    style_metadata character varying(2000),
    original_image_file_id character varying(36) NOT NULL REFERENCES files(id),
    thumbnail_file_id character varying(36) REFERENCES files(id),
    icon_file_id character varying(36) REFERENCES files(id),
    pdb_file_file_id character varying(36) REFERENCES files(id),
    org_id character varying(36) REFERENCES organizations(id),
    created_at timestamp(6) without time zone NOT NULL,
    updated_at timestamp(6) without time zone,
    CONSTRAINT protein_recent_source_type_check CHECK (
        (source_type)::text = ANY ((ARRAY['PDB_SEARCH', 'FILE_UPLOAD'])::character varying[]::text[])
    ),
    CONSTRAINT protein_recent_status_check CHECK (
        (status)::text = ANY ((ARRAY['PENDING', 'PROCESSING', 'COMPLETED', 'FAILED'])::character varying[]::text[])
    )
);
