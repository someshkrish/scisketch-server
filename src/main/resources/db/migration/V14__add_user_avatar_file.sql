-- A user-uploaded profile photo, tracked like every other owned file (Sketch.thumbnailFile,
-- Graph.imageFile, ...) instead of overwriting the legacy OAuth-provided profile_image_url
-- string column, which stays as the fallback until a custom photo is uploaded.
ALTER TABLE users ADD COLUMN avatar_file_id character varying(36) REFERENCES files(id);
