-- Notes: material a scientist collects (text, links, papers, images, AI answers) and groups into notebooks,
-- so an agent (MCP) can build a figure from it and cite it. See docs/notes-feature/NOTES_PRD.md and NOTES_DESIGN.md.
--
-- Private to the saver. Note bodies are untrusted web text: they are returned to agents inside an
-- "untrusted" envelope and never to viewers of a shared sketch (sketch_note_refs keeps a citation snapshot only).

CREATE TABLE note_notebooks (
    id character varying(36) NOT NULL PRIMARY KEY,
    user_id character varying(36) NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    org_id character varying(36) REFERENCES organizations(id),
    name character varying(100) NOT NULL,
    description character varying(500),
    color character varying(9),
    archived boolean NOT NULL DEFAULT false,
    created_at timestamp(6) without time zone NOT NULL,
    updated_at timestamp(6) without time zone NOT NULL,
    version bigint NOT NULL DEFAULT 0
);

CREATE UNIQUE INDEX uq_note_notebooks_user_name ON note_notebooks (user_id, lower(name));

-- One captured thing. The Inbox is simply "a note in no notebook".
CREATE TABLE notes (
    id character varying(36) NOT NULL PRIMARY KEY,
    user_id character varying(36) NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    org_id character varying(36) REFERENCES organizations(id),
    kind character varying(12) NOT NULL
        CHECK (kind IN ('TEXT','LINK','ARTICLE','IMAGE','FILE','TABLE','AI_ANSWER','PAPER','PROTEIN','OWN')),
    title character varying(300),
    -- sanitised markdown only, never HTML; the service caps it at 200,000 characters
    body_md text,
    -- first ~300 characters, precomputed so notebook digests stay cheap
    excerpt character varying(400),
    -- written by the user's own agent (set_note_summary), never by SciSketch
    summary character varying(1000),
    why_saved character varying(300),
    -- canonical (tracking parameters and fragment removed)
    source_url character varying(2000),
    source_domain character varying(255),
    -- whitelisted keys only (doi, authors, journal, year, aiProduct, model, conversationUrl, citations, ...), as JSON text
    source_meta text NOT NULL DEFAULT '{}',
    -- an image the user already owns (files row, category UPLOAD), so it can be dropped on a slide
    file_id character varying(36) REFERENCES files(id) ON DELETE SET NULL,
    captured_via character varying(16) NOT NULL
        CHECK (captured_via IN ('WEB_APP','EXTENSION','EXT_AI_BUTTON','MCP','IMPORT')),
    -- false when a model re-typed the text (MCP add_note), so the UI can say "may be paraphrased"
    verbatim boolean NOT NULL DEFAULT true,
    -- idempotency key from the extension, so a retried capture never duplicates
    client_capture_id character varying(64),
    content_hash character varying(64) NOT NULL,
    pinned boolean NOT NULL DEFAULT false,
    -- lower-case, comma separated
    tags character varying(600) NOT NULL DEFAULT '',
    tsv tsvector GENERATED ALWAYS AS (
        to_tsvector('simple', coalesce(title, '') || ' ' || coalesce(body_md, '') || ' ' || coalesce(why_saved, ''))
    ) STORED,
    created_at timestamp(6) without time zone NOT NULL,
    updated_at timestamp(6) without time zone NOT NULL
);

CREATE INDEX idx_notes_user_created ON notes (user_id, created_at DESC);
CREATE INDEX idx_notes_tsv ON notes USING gin (tsv);
-- saving the same selection twice returns the existing note
CREATE UNIQUE INDEX uq_notes_user_hash ON notes (user_id, content_hash);
CREATE UNIQUE INDEX uq_notes_user_capture_id ON notes (user_id, client_capture_id) WHERE client_capture_id IS NOT NULL;

-- A note can sit in several notebooks (one paper can serve two figures).
CREATE TABLE notebook_notes (
    notebook_id character varying(36) NOT NULL REFERENCES note_notebooks(id) ON DELETE CASCADE,
    note_id character varying(36) NOT NULL REFERENCES notes(id) ON DELETE CASCADE,
    position integer NOT NULL DEFAULT 0,
    added_at timestamp(6) without time zone NOT NULL,
    PRIMARY KEY (notebook_id, note_id)
);

CREATE INDEX idx_notebook_notes_note ON notebook_notes (note_id);

-- Provenance: which notes fed which slide. `citation` is a frozen snapshot (title, source, authors, year, doi) so
-- deleting a note never silently drops a reference from a sketch someone else is viewing, and viewers never read note bodies.
CREATE TABLE sketch_note_refs (
    id character varying(36) NOT NULL PRIMARY KEY,
    sketch_id character varying(36) NOT NULL REFERENCES sketches(id) ON DELETE CASCADE,
    note_id character varying(36) REFERENCES notes(id) ON DELETE SET NULL,
    slide_id character varying(100),
    citation text NOT NULL,
    created_by character varying(36) NOT NULL REFERENCES users(id),
    created_at timestamp(6) without time zone NOT NULL
);

CREATE INDEX idx_sketch_note_refs_sketch ON sketch_note_refs (sketch_id);
CREATE UNIQUE INDEX uq_sketch_note_refs ON sketch_note_refs (sketch_id, coalesce(slide_id, ''), note_id) WHERE note_id IS NOT NULL;
