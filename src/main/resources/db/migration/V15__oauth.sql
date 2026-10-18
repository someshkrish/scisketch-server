-- OAuth 2.1 authorization server (public clients + PKCE). See docs/notes-feature/OAUTH_PLAN.md.
--
-- An OAuth grant is stored as an api_tokens row of kind 'OAUTH': the same sk_sci_ access token,
-- scopes, org pin, audit and revocation as a personal token, so ApiTokenAuthFilter and
-- @TokenScope work unchanged. expires_at on such a row is the ACCESS token's expiry (about an
-- hour); the refresh token's own expiry is refresh_expires_at.

CREATE TABLE oauth_clients (
    client_id character varying(64) NOT NULL PRIMARY KEY,
    client_name character varying(100) NOT NULL,
    -- space-separated, exact-match (loopback hosts match on any port)
    redirect_uris character varying(2500) NOT NULL,
    -- STATIC = pre-registered in config (the browser extension), DYNAMIC = RFC 7591 registration
    registration character varying(10) NOT NULL,
    -- ceiling on the scopes this client may ever be granted (space-separated)
    max_scopes character varying(1000) NOT NULL,
    created_at timestamp(6) without time zone NOT NULL,
    last_used_at timestamp(6) without time zone
);

CREATE TABLE oauth_auth_codes (
    code_hash character varying(64) NOT NULL PRIMARY KEY,
    client_id character varying(64) NOT NULL REFERENCES oauth_clients(client_id) ON DELETE CASCADE,
    user_id character varying(36) NOT NULL REFERENCES users(id),
    org_id character varying(36) NOT NULL REFERENCES organizations(id),
    scopes character varying(1000) NOT NULL,
    redirect_uri character varying(600) NOT NULL,
    code_challenge character varying(128) NOT NULL,
    resource character varying(300),
    expires_at timestamp(6) without time zone NOT NULL,
    used_at timestamp(6) without time zone,
    -- the api_tokens row minted from this code, so a replayed code can revoke it
    issued_token_id character varying(36)
);

CREATE INDEX idx_oauth_auth_codes_expires ON oauth_auth_codes (expires_at);

ALTER TABLE api_tokens
    ADD COLUMN kind character varying(10) NOT NULL DEFAULT 'PAT',
    ADD COLUMN client_id character varying(64) REFERENCES oauth_clients(client_id) ON DELETE SET NULL,
    ADD COLUMN refresh_hash character varying(64),
    ADD COLUMN prev_refresh_hash character varying(64),
    ADD COLUMN refresh_expires_at timestamp(6) without time zone,
    ADD COLUMN refresh_rotated_at timestamp(6) without time zone;

CREATE UNIQUE INDEX uq_api_tokens_refresh_hash ON api_tokens (refresh_hash) WHERE refresh_hash IS NOT NULL;
CREATE INDEX idx_api_tokens_prev_refresh_hash ON api_tokens (prev_refresh_hash) WHERE prev_refresh_hash IS NOT NULL;
CREATE INDEX idx_api_tokens_user_kind ON api_tokens (user_id, kind);
