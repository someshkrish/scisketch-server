-- Phase 11b — an icon becomes a real row instead of an encoded S3 key.
-- Supersedes the 2026-08-17/2026-08-18 key-encoding decision: name and
-- category now live in columns, the S3 key becomes opaque
-- (icons/<uuid>.<ext>). No data migration here — the `icons` table this
-- augments (FileAsset rows with category=ICON) is empty as of Phase 3's
-- close, so there is nothing to convert; any legacy key-encoded row is
-- handled by a runtime fallback in IconKeyCodec, not a one-time migration.

CREATE TABLE icons (
    id character varying(36) PRIMARY KEY,
    file_id character varying(36) NOT NULL UNIQUE REFERENCES files(id) ON DELETE CASCADE,
    asset_slug character varying(80) NOT NULL,
    category_slug character varying(50) NOT NULL REFERENCES icon_categories(slug),
    subcategory_slug character varying(50),
    variant character varying(80),
    canonical_name character varying(255) NOT NULL,
    created_at timestamp(6) without time zone NOT NULL,
    updated_at timestamp(6) without time zone NOT NULL,
    CONSTRAINT fk_icons_subcategory FOREIGN KEY (category_slug, subcategory_slug)
        REFERENCES icon_subcategories(category_slug, slug)
);

CREATE TABLE icon_tags (
    id character varying(36) PRIMARY KEY,
    icon_id character varying(36) NOT NULL REFERENCES icons(id) ON DELETE CASCADE,
    category_slug character varying(50) NOT NULL REFERENCES icon_categories(slug),
    subcategory_slug character varying(50),
    CONSTRAINT fk_icon_tags_subcategory FOREIGN KEY (category_slug, subcategory_slug)
        REFERENCES icon_subcategories(category_slug, slug)
);
