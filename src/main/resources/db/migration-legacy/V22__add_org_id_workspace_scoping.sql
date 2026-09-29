-- Backfills the org_id workspace-scoping column onto the seven tables that only ever
-- got it via dev's Hibernate ddl-auto=update (files, folders, sketches, datasets, graphs,
-- sub_datasets, protein_recent) -- see each entity's @JoinColumn(name = "org_id") and the
-- root CLAUDE.md / scisketch-server/README.md note on this gap. Written idempotently
-- (IF NOT EXISTS / existence checks before adding constraints) because production's schema
-- already has these columns from a prior out-of-band change, not from a migration -- this
-- must be a safe no-op there and a real create on a fresh Flyway-only rebuild (local cold
-- mode). Nullable, matching every other org_id column already covered by V8/V10/V13 --
-- stamped once at creation from the caller's active workspace, never backfilled for
-- pre-existing rows.

ALTER TABLE public.files          ADD COLUMN IF NOT EXISTS org_id character varying(36);
ALTER TABLE public.folders        ADD COLUMN IF NOT EXISTS org_id character varying(36);
ALTER TABLE public.sketches       ADD COLUMN IF NOT EXISTS org_id character varying(36);
ALTER TABLE public.datasets       ADD COLUMN IF NOT EXISTS org_id character varying(36);
ALTER TABLE public.graphs         ADD COLUMN IF NOT EXISTS org_id character varying(36);
ALTER TABLE public.sub_datasets   ADD COLUMN IF NOT EXISTS org_id character varying(36);
ALTER TABLE public.protein_recent ADD COLUMN IF NOT EXISTS org_id character varying(36);

DO $$
DECLARE
    t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['files', 'folders', 'sketches', 'datasets', 'graphs', 'sub_datasets', 'protein_recent']
    LOOP
        IF NOT EXISTS (
            SELECT 1
            FROM information_schema.table_constraints tc
            JOIN information_schema.key_column_usage kcu
              ON tc.constraint_name = kcu.constraint_name
             AND tc.table_schema = kcu.table_schema
            WHERE tc.table_schema = 'public'
              AND tc.table_name = t
              AND tc.constraint_type = 'FOREIGN KEY'
              AND kcu.column_name = 'org_id'
        ) THEN
            EXECUTE format(
                'ALTER TABLE public.%I ADD CONSTRAINT fk_%s_org FOREIGN KEY (org_id) REFERENCES public.organizations(id)',
                t, t
            );
        END IF;
    END LOOP;
END $$;
