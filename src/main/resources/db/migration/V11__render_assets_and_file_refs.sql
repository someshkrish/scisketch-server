-- Sketch file references + render assets.
--
-- Two independent pieces that ship together because the picker/import feature needs both
-- (design record: docs/graph-image-wiring/PLAN.md "Revision 9/10", decisions:
-- docs/graph-image-wiring/IMPLEMENTATION.md).
--
-- 1. files.category gains RENDITION: derived, system-generated images (low-resolution
--    previews of slides and graphs). The category list is duplicated in this DB-level
--    CHECK, independent of the Java FileCategory enum (see legacy V15 for the same
--    lesson with SYSTEM_USAGE), so both must change together or every insert of the new
--    category fails with files_category_check. RENDITION is excluded from storage usage
--    in StorageController.EXCLUDED_CATEGORIES -- renditions are system storage, never
--    billed to a user.
--
-- 2. sketch_file_refs: "which files does this sketch's scene graph point at". Files are
--    owner-only (FileService.requireOwned), so a person viewing a SHARED sketch could
--    never load the owner's images inside it. FileAccessService.requireReadable now
--    also allows a file when it is listed here for a sketch the caller can VIEW, with
--    the sharing decision itself still made by AccessControlService on every request.
--    The list is rebuilt on every scene-graph save (SketchFileRefService).
--
-- 3. sketch_render_assets: one row per slide (or per graph) holding its LOW-resolution
--    preview file, used by the paginated pickers. Created now, populated by the
--    rendition job in a later step; the schema ships first so the entity, the delete
--    path and the access rule are all in place before any rows exist.

-- ---------------------------------------------------------------- files.category

ALTER TABLE files DROP CONSTRAINT files_category_check;

ALTER TABLE files ADD CONSTRAINT files_category_check CHECK (
    (category)::text = ANY ((ARRAY[
        'SKETCH', 'DATASET', 'GRAPH', 'PROTEIN', 'PUBLISHED_TEMPLATE',
        'UPLOAD', 'EXPORT', 'ICON', 'SYSTEM_USAGE', 'RENDITION'
    ])::character varying[]::text[])
);

-- ---------------------------------------------------------------- sketch_file_refs

-- Composite primary key (sketch_id, file_id): a sketch references a file at most once no
-- matter how many nodes use it. Both foreign keys cascade:
--   * sketch deleted -> its references vanish (SketchController.deleteSketch relies on
--     this; it does not delete refs itself).
--   * file deleted   -> references to it vanish, so deleting a file can never fail on
--     this table. The "this upload is still used by N sketches" guard is a service-level
--     rule (SketchFileRefService.usageCount), not an FK restriction.
CREATE TABLE sketch_file_refs (
    sketch_id character varying(36) NOT NULL REFERENCES sketches(id) ON DELETE CASCADE,
    file_id character varying(36) NOT NULL REFERENCES files(id) ON DELETE CASCADE,
    created_at timestamp(6) without time zone NOT NULL,
    PRIMARY KEY (sketch_id, file_id)
);

-- requireReadable looks up by file_id ("which sketches contain this file"); the primary
-- key already serves lookups by sketch_id.
CREATE INDEX idx_sketch_file_refs_file_id ON sketch_file_refs (file_id);

-- ---------------------------------------------------------------- sketch_render_assets

-- item_id is a slide id (taken from the scene graph layer id, up to 255 chars like
-- sketch_meta.slide_id) when kind = 'SLIDE', or a graphs.id when kind = 'GRAPH'.
-- Deliberately NOT sketch_meta: that table is deleted and re-inserted on every save, so
-- any file id kept there would be lost every minute.
-- low_file_id is ON DELETE SET NULL: deleting the preview file must not delete the row
-- (the job regenerates it); the sketch cascade deletes rows, and the application deletes
-- the now-orphaned preview files itself (SketchController.deleteSketch).
CREATE TABLE sketch_render_assets (
    id character varying(36) NOT NULL PRIMARY KEY,
    sketch_id character varying(36) NOT NULL REFERENCES sketches(id) ON DELETE CASCADE,
    kind character varying(10) NOT NULL,
    item_id character varying(255) NOT NULL,
    item_name character varying(255),
    position integer,
    content_hash character varying(64),
    low_file_id character varying(36) REFERENCES files(id) ON DELETE SET NULL,
    low_width integer,
    low_height integer,
    status character varying(10) NOT NULL,
    error character varying(1000),
    created_at timestamp(6) without time zone NOT NULL,
    updated_at timestamp(6) without time zone NOT NULL,
    CONSTRAINT sketch_render_assets_kind_check CHECK (kind IN ('SLIDE', 'GRAPH')),
    CONSTRAINT sketch_render_assets_status_check CHECK (status IN ('PENDING', 'READY', 'FAILED')),
    CONSTRAINT uq_sketch_render_assets_item UNIQUE (sketch_id, kind, item_id)
);

-- Backs the paginated slide list (ordered by position) and the graph lookups.
CREATE INDEX idx_sketch_render_assets_sketch_kind_pos ON sketch_render_assets (sketch_id, kind, position);

-- Backs the "who may read this preview file" lookup in FileAccessService.
CREATE INDEX idx_sketch_render_assets_low_file ON sketch_render_assets (low_file_id);
