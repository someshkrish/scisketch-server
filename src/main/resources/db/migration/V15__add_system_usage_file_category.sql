-- files.category has its own DB-level allow-list independent of the Java FileCategory
-- enum (see V3__add_icon_category.sql) -- adding SYSTEM_USAGE there without updating
-- this constraint too makes every avatar upload fail with files_category_check.
ALTER TABLE files DROP CONSTRAINT files_category_check;

ALTER TABLE files ADD CONSTRAINT files_category_check
    CHECK (((category)::text = ANY ((ARRAY['SKETCH'::character varying, 'DATASET'::character varying, 'GRAPH'::character varying, 'PROTEIN'::character varying, 'PUBLISHED_TEMPLATE'::character varying, 'UPLOAD'::character varying, 'EXPORT'::character varying, 'ICON'::character varying, 'SYSTEM_USAGE'::character varying])::text[])));
