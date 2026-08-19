-- Phase 11g -- indexes named parts (marked in 11f) at publish time, so a
-- part is searchable/placeable without knowing which icon it lives inside.
-- Rows are derived from the published artifact and regenerated wholesale
-- on every republish (see AdminIconController.replace()), so they cannot
-- drift from the artwork the way option A's per-layer publishes could.

CREATE TABLE icon_parts (
    id character varying(36) PRIMARY KEY,
    icon_id character varying(36) NOT NULL
        REFERENCES icons(id) ON DELETE CASCADE,
    node_id character varying(120) NOT NULL,
    part_slug character varying(80) NOT NULL,
    part_name character varying(120) NOT NULL,
    sort_order integer NOT NULL,
    CONSTRAINT uq_icon_parts_icon_node UNIQUE (icon_id, node_id)
);

CREATE INDEX idx_icon_parts_icon ON icon_parts(icon_id);
