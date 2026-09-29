-- Sketches & Publishing. See scisketch-server/README.md "5. Sketches & Publishing" for
-- the narrative and ER diagram this mirrors exactly. published_sketches (the public
-- template gallery) is deliberately NOT org-scoped.

CREATE TABLE sketches (
    id character varying(36) NOT NULL PRIMARY KEY,
    name character varying(255) NOT NULL,
    description character varying(2000),
    type integer NOT NULL, -- 1=Illustration, 3=Poster, 4=Graph
    owner_user_id character varying(36) NOT NULL REFERENCES users(id),
    folder_id character varying(36) REFERENCES folders(id),
    org_id character varying(36) REFERENCES organizations(id),
    file_id character varying(36) REFERENCES files(id),
    thumbnail_file_id character varying(36) REFERENCES files(id),
    created_at timestamp(6) without time zone NOT NULL,
    updated_at timestamp(6) without time zone NOT NULL
);

-- Belongs to Folders & Sharing narratively -- created here because it references
-- sketches (see V4__folders_and_sharing.sql's header comment).
CREATE TABLE sketch_shares (
    id character varying(36) NOT NULL PRIMARY KEY,
    sketch_id character varying(36) NOT NULL REFERENCES sketches(id),
    shared_with_user_id character varying(36) REFERENCES users(id),
    shared_with_org_id character varying(36) REFERENCES organizations(id),
    permission character varying(10) NOT NULL,
    shared_by_user_id character varying(36) NOT NULL REFERENCES users(id),
    derived_from_share_id character varying(36) REFERENCES sketch_shares(id),
    created_at timestamp(6) without time zone NOT NULL,
    revoked_at timestamp(6) without time zone,
    revoked_by_user_id character varying(36) REFERENCES users(id),
    CONSTRAINT chk_sketch_share_target CHECK (
        (shared_with_user_id IS NOT NULL) != (shared_with_org_id IS NOT NULL)
    )
);

CREATE TABLE sketch_meta (
    meta_id character varying(36) NOT NULL PRIMARY KEY,
    sketch_id character varying(36) NOT NULL REFERENCES sketches(id),
    slide_id character varying(255) NOT NULL,
    slide_name character varying(255) NOT NULL
);

-- No uniqueness enforced on sketch_id -- a sketch may be (re)published more than once.
CREATE TABLE published_sketches (
    id character varying(36) NOT NULL PRIMARY KEY,
    sketch_id character varying(36) NOT NULL REFERENCES sketches(id),
    name character varying(255) NOT NULL,
    type integer NOT NULL, -- mirrors sketches.type at publish time
    category character varying(100),
    sketch_file_id character varying(36) REFERENCES files(id),
    thumbnail_file_id character varying(36) REFERENCES files(id),
    demo_file_id character varying(36) REFERENCES files(id),
    created_at timestamp(6) without time zone NOT NULL,
    updated_at timestamp(6) without time zone NOT NULL
);

CREATE TABLE published_sketch_meta (
    id character varying(36) NOT NULL PRIMARY KEY,
    published_sketch_id character varying(36) NOT NULL UNIQUE REFERENCES published_sketches(id),
    description text,
    acknowledgements text,
    references_text text
);

CREATE TABLE published_sketch_metrics (
    id character varying(36) NOT NULL PRIMARY KEY,
    published_sketch_id character varying(36) NOT NULL UNIQUE REFERENCES published_sketches(id),
    view_count integer NOT NULL,
    like_count integer NOT NULL,
    usage_count integer NOT NULL
);

-- Records a user's own copy (sketch_id) alongside the template it was copied from
-- (published_sketch_id).
CREATE TABLE user_published_sketches_mapping (
    id character varying(36) NOT NULL PRIMARY KEY,
    user_id character varying(36) NOT NULL REFERENCES users(id),
    sketch_id character varying(36) NOT NULL REFERENCES sketches(id),
    published_sketch_id character varying(36) NOT NULL REFERENCES published_sketches(id)
);
