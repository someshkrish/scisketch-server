ALTER TABLE files DROP CONSTRAINT files_category_check;

ALTER TABLE files ADD CONSTRAINT files_category_check
    CHECK (((category)::text = ANY ((ARRAY['SKETCH'::character varying, 'DATASET'::character varying, 'GRAPH'::character varying, 'PROTEIN'::character varying, 'PUBLISHED_TEMPLATE'::character varying, 'UPLOAD'::character varying, 'EXPORT'::character varying, 'ICON'::character varying])::text[])));
