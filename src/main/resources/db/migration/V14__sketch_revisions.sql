-- Sketch revisions: named, user-private snapshots of an illustration's saved document (all slides),
-- chained by lineage. See REVISIONING_PLAN.md.
--
--  * sketch_revisions: one row per revision. The snapshot itself is a files row (category REVISION,
--    counted toward the workspace's storage). Private to user_id: every read filters on it. parent_id is
--    the revision the user's working copy was based on when this one was saved (lineage); the service
--    re-points children before deleting a revision, so the chain never breaks. At most one revision per
--    sketch is the owner's "final" (what viewers and publishing use).
--  * sketch_revision_base: per (sketch, user), the revision the working copy currently derives from; the
--    next saved revision takes it as its parent.
--  * files.category gains REVISION.

ALTER TABLE files DROP CONSTRAINT files_category_check;

ALTER TABLE files ADD CONSTRAINT files_category_check CHECK (
    (category)::text = ANY ((ARRAY[
        'SKETCH', 'DATASET', 'GRAPH', 'PROTEIN', 'PUBLISHED_TEMPLATE',
        'UPLOAD', 'EXPORT', 'ICON', 'SYSTEM_USAGE', 'RENDITION', 'REVISION'
    ])::character varying[]::text[])
);

CREATE TABLE sketch_revisions (
    id character varying(36) NOT NULL PRIMARY KEY,
    sketch_id character varying(36) NOT NULL REFERENCES sketches(id) ON DELETE CASCADE,
    user_id character varying(36) NOT NULL REFERENCES users(id),
    parent_id character varying(36) REFERENCES sketch_revisions(id) ON DELETE SET NULL,
    name character varying(80) NOT NULL,
    file_id character varying(36) NOT NULL REFERENCES files(id),
    content_hash character varying(64) NOT NULL,
    slide_count integer NOT NULL,
    source character varying(8) NOT NULL CHECK (source IN ('UI', 'MCP')),
    source_label character varying(120),
    is_final boolean NOT NULL DEFAULT false,
    created_at timestamp(6) without time zone NOT NULL
);

CREATE INDEX idx_sketch_revisions_user ON sketch_revisions (sketch_id, user_id, created_at DESC);
CREATE INDEX idx_sketch_revisions_parent ON sketch_revisions (parent_id);
CREATE UNIQUE INDEX uq_sketch_revisions_final ON sketch_revisions (sketch_id) WHERE is_final;

CREATE TABLE sketch_revision_base (
    sketch_id character varying(36) NOT NULL REFERENCES sketches(id) ON DELETE CASCADE,
    user_id character varying(36) NOT NULL REFERENCES users(id),
    revision_id character varying(36) REFERENCES sketch_revisions(id) ON DELETE SET NULL,
    PRIMARY KEY (sketch_id, user_id)
);
