-- Notes can hold a PDF: the file is stored as category NOTE_FILE (the user's own content, so it counts toward their
-- storage, but it is only ever served to its owner and is not an "upload" the editor offers for slides).
ALTER TABLE files DROP CONSTRAINT files_category_check;

ALTER TABLE files ADD CONSTRAINT files_category_check CHECK (
    (category)::text = ANY ((ARRAY[
        'SKETCH', 'DATASET', 'GRAPH', 'PROTEIN', 'PUBLISHED_TEMPLATE',
        'UPLOAD', 'EXPORT', 'ICON', 'SYSTEM_USAGE', 'RENDITION', 'REVISION', 'NOTE_FILE'
    ])::character varying[]::text[])
);
