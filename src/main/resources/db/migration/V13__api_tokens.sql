-- Personal access tokens for non-browser clients (the MCP server). See
-- MCP_INTEGRATION_PLAN.md §1. The secret itself is never stored: only its SHA-256
-- (the secret is 256 bits of CSPRNG output, so a fast hash is appropriate and lets
-- us look it up per request). A token is pinned to one org and carries an explicit
-- scope list (space-separated, OAuth `scope` style, so a later OAuth phase can reuse it).

CREATE TABLE api_tokens (
    id character varying(36) NOT NULL PRIMARY KEY,
    user_id character varying(36) NOT NULL REFERENCES users(id),
    org_id character varying(36) NOT NULL REFERENCES organizations(id),
    name character varying(60) NOT NULL,
    token_hash character varying(64) NOT NULL,
    token_prefix character varying(16) NOT NULL,
    scopes character varying(1000) NOT NULL,
    created_at timestamp(6) without time zone NOT NULL,
    expires_at timestamp(6) without time zone NOT NULL,
    last_used_at timestamp(6) without time zone,
    last_used_ip character varying(64),
    revoked_at timestamp(6) without time zone
);

CREATE UNIQUE INDEX uq_api_tokens_token_hash ON api_tokens (token_hash);
CREATE INDEX idx_api_tokens_user ON api_tokens (user_id);

-- Append-only request log per token. token_id is deliberately NOT a foreign key so the
-- trail outlives a purged token row.
CREATE TABLE api_token_audit (
    id bigserial PRIMARY KEY,
    token_id character varying(36) NOT NULL,
    user_id character varying(36) NOT NULL,
    occurred_at timestamp(6) without time zone NOT NULL,
    method character varying(10) NOT NULL,
    path character varying(255) NOT NULL,
    status integer NOT NULL,
    ip character varying(64)
);

CREATE INDEX idx_api_token_audit_token_time ON api_token_audit (token_id, occurred_at);
CREATE INDEX idx_api_token_audit_time ON api_token_audit (occurred_at);
