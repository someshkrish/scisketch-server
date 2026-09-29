-- Backfills the notifications.type CHECK constraint that V18 assumes already exists (it
-- DROPs "notifications_type_check" before recreating it with two more allowed values) --
-- no earlier migration ever created it; V10__add_invitations_and_notifications.sql's
-- CREATE TABLE left `type` unconstrained. Production's actual schema already has this
-- constraint from an out-of-band change (same root cause as V22's org_id gap), so this
-- must be a safe no-op there and a real create on a fresh Flyway-only rebuild (local cold
-- mode) -- hence the existence check rather than a plain ADD CONSTRAINT. Positioned between
-- V17 and V18 (Flyway's dotted versioning) rather than folded into V18 itself, so V18's
-- already-applied file and checksum stay untouched.

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'notifications_type_check'
    ) THEN
        ALTER TABLE public.notifications ADD CONSTRAINT notifications_type_check
            CHECK (((type)::text = ANY ((ARRAY['ORG_JOIN_REQUEST'::character varying, 'ORG_JOIN_APPROVED'::character varying, 'ORG_JOIN_REJECTED'::character varying])::text[])));
    END IF;
END $$;
