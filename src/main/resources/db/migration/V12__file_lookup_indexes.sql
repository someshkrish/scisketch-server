-- Indexes for the new read-access and picker lookups (see V11 and
-- docs/graph-image-wiring/IMPLEMENTATION.md). Separate from V11 so V11 stays untouched
-- once it has run anywhere (Flyway checksums applied files).
--
-- FileAccessService.canRead also lets a viewer load two kinds of file that are not in any
-- scene graph: a sketch's thumbnail and a graph's rendered image, each readable by anyone
-- who can VIEW the sketch they belong to. Both are "which sketch/graph owns this file id"
-- lookups on a foreign-key column that had no index.
CREATE INDEX idx_sketches_thumbnail_file ON sketches (thumbnail_file_id);
CREATE INDEX idx_graphs_image_file ON graphs (image_file_id);

-- The graph picker filters graphs by the sketch ("project") their dataset belongs to.
CREATE INDEX idx_datasets_project_id ON datasets (project_id);

-- A dataset's data file and a graph's sub-dataset file (the filtered rows it is drawn from) are
-- readable by anyone who can VIEW the sketch they belong to -- the same lookup shape.
CREATE INDEX idx_datasets_file ON datasets (file_id);
CREATE INDEX idx_sub_datasets_file ON sub_datasets (file_id);
