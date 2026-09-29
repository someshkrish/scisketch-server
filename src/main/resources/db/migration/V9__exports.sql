-- Exports. See scisketch-server/README.md "9. Exports" for the narrative and ER
-- diagram this mirrors exactly. Completed exports auto-delete ~30 minutes after
-- completion (ExportCleanupService, root CLAUDE.md convention #5).
--
-- destination/cloud_folder_id/cloud_folder_name/external_file_url/cloud_error_code
-- record where a cloud delivery went at the time it happened -- a point-in-time
-- snapshot, not a DB FK to cloud_export_targets (V10__cloud_export_destinations.sql),
-- so they stay correct even if the remembered target is later repointed.

CREATE TABLE export_jobs (
    id character varying(36) NOT NULL PRIMARY KEY,
    sketch_id character varying(36) NOT NULL REFERENCES sketches(id),
    user_id character varying(36) NOT NULL REFERENCES users(id),
    status character varying(50) NOT NULL, -- PENDING | RUNNING | COMPLETED | FAILED
    format character varying(10) NOT NULL, -- pdf | pptx
    export_dpi integer,
    color_space character varying(50),
    img_format character varying(10),
    pdf_quality double precision,
    file_url character varying(1000),
    result_file_id character varying(36) REFERENCES files(id),
    result_filename character varying(255),
    content_type character varying(100),
    error_message character varying(2000),
    destination character varying(20) NOT NULL DEFAULT 'DOWNLOAD', -- 'DOWNLOAD' or a CloudProvider name
    cloud_folder_id character varying(255),
    cloud_folder_name character varying(255),
    external_file_url character varying(1000),
    cloud_error_code character varying(50),
    created_at timestamp(6) without time zone NOT NULL,
    started_at timestamp(6) without time zone,
    completed_at timestamp(6) without time zone,
    updated_at timestamp(6) without time zone NOT NULL
);
