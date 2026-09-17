-- Persists each user's chosen UI language server-side (Account Settings' "Language"
-- section) so it follows them across devices/browsers, not just the current browser's
-- localStorage. One row per user, created lazily on first save -- no row means "never
-- set a preference", and the client falls back to its own locally-detected default.
-- `language` is a small numeric code, not the BCP-47 string, matching the client's
-- SUPPORTED_LOCALES ordering (1=English, 2=Tamil, 3=Hindi -- see Language.java).

CREATE TABLE user_preferences (
    user_id character varying(36) PRIMARY KEY REFERENCES users(id),
    language smallint NOT NULL
);
