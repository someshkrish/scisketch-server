-- Backfills two auth tables that only ever existed via dev's Hibernate ddl-auto=update:
-- revoked_tokens (RevokedToken.java) and user_session_state (UserSessionState.java) --
-- see scisketch-server/README.md Identity & Auth section and the root CLAUDE.md /
-- README note on this class of gap (same root cause as V22's org_id columns). No
-- migration ever created either table. session_version originally lived directly on
-- users (see V1__init.sql) before being split out into its own table for the same
-- reason password_credentials was: keep a high-churn write (every logout bumps it) off
-- the users row itself.
--
-- Written idempotently (IF NOT EXISTS / existence checks) because production's schema
-- already has these from an out-of-band change, not from a migration -- this must be a
-- safe no-op there and a real create on a fresh Flyway-only rebuild (local cold mode).
-- users.session_version itself is left in place, unused by the entity -- Hibernate's
-- ddl-auto=update never dropped it and dropping it isn't required for schema-validate
-- to pass.

CREATE TABLE IF NOT EXISTS public.revoked_tokens (
    id character varying(36) NOT NULL,
    revoked_at timestamp(6) without time zone NOT NULL,
    expires_at timestamp(6) without time zone NOT NULL,
    CONSTRAINT revoked_tokens_pkey PRIMARY KEY (id)
);

CREATE TABLE IF NOT EXISTS public.user_session_state (
    user_id character varying(36) NOT NULL,
    session_version integer NOT NULL DEFAULT 0,
    CONSTRAINT user_session_state_pkey PRIMARY KEY (user_id)
);

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1
        FROM information_schema.table_constraints tc
        JOIN information_schema.key_column_usage kcu
          ON tc.constraint_name = kcu.constraint_name
         AND tc.table_schema = kcu.table_schema
        WHERE tc.table_schema = 'public'
          AND tc.table_name = 'user_session_state'
          AND tc.constraint_type = 'FOREIGN KEY'
          AND kcu.column_name = 'user_id'
    ) THEN
        ALTER TABLE public.user_session_state
            ADD CONSTRAINT fk_user_session_state_user FOREIGN KEY (user_id) REFERENCES public.users(id);
    END IF;
END $$;

-- Backfill: every existing user gets a row -- a missing row means a pre-existing
-- account would fail closed on next login, per UserSessionState's own docstring --
-- seeded from the legacy users.session_version column so nobody's already-issued
-- tokens are invalidated by this migration itself.
INSERT INTO public.user_session_state (user_id, session_version)
SELECT u.id, COALESCE(u.session_version, 0)
FROM public.users u
WHERE NOT EXISTS (
    SELECT 1 FROM public.user_session_state s WHERE s.user_id = u.id
);
