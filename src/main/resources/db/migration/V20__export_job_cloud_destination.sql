-- Cloud export destinations: where a finished export is delivered (DOWNLOAD keeps today's
-- presigned-URL flow). New NOT NULL column carries a DEFAULT because export_jobs already has rows.
ALTER TABLE export_jobs ADD COLUMN destination character varying(20) NOT NULL DEFAULT 'DOWNLOAD';
ALTER TABLE export_jobs ADD COLUMN cloud_folder_id character varying(255);
ALTER TABLE export_jobs ADD COLUMN cloud_folder_name character varying(255);
ALTER TABLE export_jobs ADD COLUMN external_file_url character varying(1000);
ALTER TABLE export_jobs ADD COLUMN cloud_error_code character varying(50);
