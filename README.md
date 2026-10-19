# SciSketch Server

Spring Boot backend for SciSketch — a scientific illustration and protein visualization platform.

---

## Database ER Diagram

> **Tables** (52): `users`, `password_credentials`, `user_identities`, `revoked_tokens`, `user_session_state`, `user_preferences`, `organizations`, `org_memberships`, `org_staff`, `org_invite_codes`, `org_join_requests`, `notifications`, `files`, `folders`, `folder_shares`, `sketch_shares`, `resource_share_links`, `sketches`, `sketch_meta`, `sketch_file_refs`, `sketch_revisions`, `sketch_revision_base`, `sketch_render_assets`, `published_sketches`, `published_sketch_meta`, `published_sketch_metrics`, `user_published_sketches_mapping`, `datasets`, `sub_datasets`, `sheet_column_types`, `graphs`, `graph_configs`, `graph_filters`, `graph_style_overrides`, `analyses`, `protein_recent`, `icons`, `icon_categories`, `icon_subcategories`, `icon_tags`, `icon_parts`, `export_jobs`, `cloud_storage_connections`, `cloud_export_targets`, `api_tokens`, `api_token_audit`, `oauth_clients`, `oauth_auth_codes`, `note_notebooks`, `notes`, `notebook_notes`, `sketch_note_refs`
> **Enums** (stored as strings via `@Enumerated(EnumType.STRING)`): `AuthProvider`, `ProcessingStatus`, `SourceType`, `SharePermission`, `MembershipRole`, `MembershipStatus`, `JoinRequestStatus`, `NotificationType`, `FileCategory`, `CloudProvider`
>
> Flyway owns schema creation/changes in **both** dev and prod (`src/main/resources/db/migration/`, `V1`–`V12`: `V1`–`V10` one file per domain below, `V11` adds `sketch_file_refs` and `sketch_render_assets`, `V12` adds lookup indexes for the file-access rules, `V15` adds the OAuth tables (§11), `V16` the Notes tables (§12) — no live environment existed yet when this was set up, so the schema was written clean from the start rather than as incremental patches). Hibernate is `ddl-auto=validate`-only everywhere, never `create`/`update`. Dev's `app.db-init-mode` only controls whether/how Flyway runs on a given local startup — `cold` drops the schema and replays every migration from scratch, `warm` (the default) skips Flyway entirely and just boots against whatever schema is already there; see `JpaConfig`. See "Adding a schema change" below for how a new table or column ships incrementally from here on. The diagram below reflects the actual current schema, grouped by domain to stay readable; cross-domain relationships are called out under each group and in "Cross-domain relationships" at the end.

### Adding a schema change

Prod never runs `cold` or `warm` — those are local-dev-only (see above). Prod's `app.db-init-mode` is pinned to `migrate` ([application-prod.properties](src/main/resources/application-prod.properties)), which just calls a plain `flyway.migrate()` on every startup. `migrate()` is inherently incremental: Flyway checks `flyway_schema_history`, skips everything already applied (checksum-validating each one so an already-shipped file can't be silently edited), and runs only the migrations with a version higher than the last one recorded. So a new table or column in prod is never a wipe — it's just the next file in sequence:

1. Add a new file `V11__whatever.sql` (next unused version number) to [src/main/resources/db/migration/](src/main/resources/db/migration/) with the `CREATE TABLE` / `ALTER TABLE` for the change.
2. Update the corresponding JPA entity in the same commit — prod's `ddl-auto=validate` means the column must exist by the time the app boots with code that maps it, so the migration and the entity change ship together.
3. Test it locally the same way prod will run it, **without wiping**: `APP_DB_INIT_MODE=migrate docker compose up -d --build` against your existing (already `warm`-built) local DB. This exercises the exact `flyway.migrate()` code path prod uses. (`cold` only proves the migration works when replayed from nothing — `migrate` proves it applies cleanly on top of what's already there, which is what actually happens in prod.)
4. Deploy normally. On startup, `flyway.migrate()` sees the new version isn't in `flyway_schema_history` yet and applies just that one.

Two rules that matter given how this schema's history started:

- **Never edit a migration file once it might have run anywhere.** Flyway checksums every applied migration and aborts `migrate()` on the next deploy if a shipped file's content changed underneath it. A fix always ships as a new, higher-numbered file — even a one-line fix to something added last week.
- **For a higher-risk change** (adding `NOT NULL` to a populated table, a long-running backfill), split it into two migrations: add the column nullable + backfill in one, enforce `NOT NULL` in a later one once the backfill is confirmed done — the same pattern `export_jobs.destination` already follows.

### Testing

```bash
cd scisketch-server && ./mvnw test -Dtest=EntitySchemaValidationTest
```

[`EntitySchemaValidationTest`](src/test/java/com/scisketch/render/EntitySchemaValidationTest.java) is the automated version of the check above: it spins up a throwaway Postgres via Testcontainers, runs every migration on it from empty (`V1` → `V12`, the same as local `cold` mode), then boots Hibernate with `ddl-auto=validate` against that freshly-built schema. If any `@Entity` in `com.scisketch.render.modal` doesn't match exactly what the migrations produce — a missing column, a missing table, a wrong type — this fails immediately with the exact mismatch (e.g. `Schema-validation: missing column [org_id] in table [files]`), rather than surfacing later as a runtime failure on `ddl-auto=validate` in prod. It needs a local Docker daemon (to run the container) but never touches your real dev/prod database — a fresh container is created and destroyed per run. Runs as part of a plain `mvn test`/`mvn package` too, no extra flags needed once Docker is available.

### 1. Identity & Auth

```mermaid
erDiagram
    users {
        VARCHAR(36)       id                 PK "UUID"
        VARCHAR(320)      email              "UNIQUE, NOT NULL"
        VARCHAR(120)      display_name       "NOT NULL"
        VARCHAR(255)      profile_image_url  "OAuth-provided fallback; superseded by avatar_file_id once a custom photo is uploaded"
        VARCHAR(36)       avatar_file_id     FK "→ files.id, nullable — custom-uploaded avatar, tracked like every other owned file"
        VARCHAR(255)      title
        VARCHAR(255)      institution
        VARCHAR(36)       last_active_org_id FK "→ organizations.id, nullable — UX default only for the workspace picker, never the security source of truth for 'active org'"
        DATETIME          created_at         "NOT NULL"
        DATETIME          updated_at         "NOT NULL"
        DATETIME          last_login_at
    }

    password_credentials {
        VARCHAR(36)       user_id         PK,FK "→ users.id, shared PK (1:1)"
        VARCHAR(120)      password_hash   "NOT NULL"
        DATETIME          created_at      "NOT NULL"
        DATETIME          updated_at      "NOT NULL"
    }

    user_identities {
        VARCHAR(36)       id               PK "UUID"
        VARCHAR(36)       user_id          FK "→ users.id, NOT NULL"
        VARCHAR(20)       provider         "ENUM AuthProvider, NOT NULL"
        VARCHAR(255)      provider_user_id "NOT NULL — UNIQUE with provider"
        VARCHAR(320)      provider_email
        DATETIME          created_at       "NOT NULL"
        DATETIME          updated_at       "NOT NULL"
        DATETIME          last_login_at
    }

    user_session_state {
        VARCHAR(36)       user_id         PK,FK "→ users.id, shared PK (1:1)"
        INT               session_version "NOT NULL, default 0 — global per-user revocation counter, bumped only on logout"
    }

    revoked_tokens {
        VARCHAR(36)       id          PK "the token's jti (UUID) — NOT a FK, just a blocklist key"
        DATETIME          expires_at  "NOT NULL — mirrors the token's own exp, so cleanup can purge safely"
        DATETIME          revoked_at  "NOT NULL"
    }

    user_preferences {
        VARCHAR(36)       user_id    PK,FK "→ users.id, shared PK (1:1) — row created lazily on first save, not at account creation"
        INT               language   "NOT NULL — numeric Language code (1=ENGLISH, 2=TAMIL, 3=HINDI), kept in sync with client SUPPORTED_LOCALES ordering, not a BCP-47 string"
    }

    users ||--o| password_credentials  : "has one (optional — MANUAL auth only)"
    users ||--o{ user_identities       : "has many"
    users ||--o| user_session_state    : "has one"
    users ||--o| user_preferences      : "has one (optional — only once a preference is saved)"
```

`session_version` moved out of `users` into its own `user_session_state` table (mirrors `password_credentials`'s shared-PK 1:1 shape) — a coarse, blunt per-user revocation counter checked against the live DB value on every authenticated request (`SecurityFilter`), incremented only by `AuthService.logout`. `revoked_tokens` is a separate, finer-grained mechanism: a pure blocklist (only revoked tokens ever get a row, keyed on the JWT's `jti` claim) used specifically to kill one superseded token (e.g. on workspace switch) without affecting any other session for that user. `RevokedTokenCleanupService` purges expired rows hourly. `user_preferences` backs the account-settings language picker (root `CLAUDE.md` convention #7) — no row means "never set a preference," and the client falls back to its own locally-detected default.

### 2. Organizations & Membership

`org_staff` replaced the old platform-wide `users.role` column — staff status is scoped to one org (gates the admin panel and licensing bypass only for that org's active session), not global.

```mermaid
erDiagram
    organizations {
        VARCHAR(36)       id                           PK "UUID"
        VARCHAR(255)      name                         "NOT NULL"
        VARCHAR(320)      billing_email
        VARCHAR(30)       plan_name                    "NOT NULL"
        INT               additional_seats             "NOT NULL, default 0"
        BOOLEAN           allow_external_sharing       "NOT NULL"
        BOOLEAN           require_sso                  "NOT NULL"
        BOOLEAN           restrict_exports_to_members  "NOT NULL"
        DATETIME          created_at                   "NOT NULL"
    }

    org_memberships {
        VARCHAR(36)       id                  PK "UUID"
        VARCHAR(36)       org_id              FK "→ organizations.id, NOT NULL"
        VARCHAR(36)       user_id             FK "→ users.id, NOT NULL — no per-user cap"
        BOOLEAN           is_home_org         "NOT NULL — descriptive only, not constrained"
        VARCHAR(20)       role                "ENUM MembershipRole, NOT NULL"
        VARCHAR(20)       status              "ENUM MembershipStatus, NOT NULL"
        VARCHAR(36)       invited_by_user_id  FK "→ users.id, nullable"
        DATETIME          joined_at
        DATETIME          removed_at
    }

    org_staff {
        VARCHAR(36)       id                  PK "UUID"
        VARCHAR(36)       org_id              FK "→ organizations.id, NOT NULL"
        VARCHAR(36)       user_id             FK "→ users.id, NOT NULL"
        VARCHAR(36)       granted_by_user_id  FK "→ users.id, NOT NULL"
        DATETIME          granted_at          "NOT NULL"
    }

    org_invite_codes {
        VARCHAR(36)       id                  PK "UUID"
        VARCHAR(36)       org_id              FK "→ organizations.id, NOT NULL"
        VARCHAR(64)       code_hash           "NOT NULL"
        VARCHAR(16)       code_encoded        "NOT NULL, default ''"
        INT               allocation          "NOT NULL — remaining redemptions"
        VARCHAR(36)       created_by_user_id  FK "→ users.id, NOT NULL"
        DATETIME          expires_at          "NOT NULL"
        DATETIME          revoked_at
        DATETIME          created_at          "NOT NULL"
    }

    org_join_requests {
        VARCHAR(36)       id                   PK "UUID"
        VARCHAR(36)       org_id               FK "→ organizations.id, NOT NULL"
        VARCHAR(36)       requesting_user_id   FK "→ users.id, NOT NULL"
        VARCHAR(36)       invite_code_id       FK "→ org_invite_codes.id, nullable"
        VARCHAR(20)       status               "ENUM JoinRequestStatus, NOT NULL"
        VARCHAR(36)       decided_by_user_id   FK "→ users.id, nullable"
        DATETIME          decided_at
        DATETIME          created_at           "NOT NULL"
    }

    notifications {
        VARCHAR(36)       id                    PK "UUID"
        VARCHAR(36)       recipient_user_id     FK "→ users.id, NOT NULL"
        VARCHAR(40)       type                  "ENUM NotificationType, NOT NULL"
        TEXT              params                "NOT NULL — small JSON object of interpolation values, snapshotted at creation; client resolves display text via i18n using type as the key, not a stored message string"
        VARCHAR(36)       related_org_id        FK "→ organizations.id, nullable"
        VARCHAR(30)       related_entity_type   "polymorphic tag, not a DB FK"
        VARCHAR(36)       related_entity_id     "polymorphic pointer, not a DB FK — e.g. an org_join_requests.id when type=ORG_JOIN_REQUEST"
        DATETIME          created_at            "NOT NULL"
        DATETIME          read_at
        DATETIME          resolved_at
    }

    organizations ||--o{ org_memberships    : "has many"
    organizations ||--o{ org_staff          : "has many"
    organizations ||--o{ org_invite_codes   : "has many"
    organizations ||--o{ org_join_requests  : "has many"
    organizations ||--o{ notifications      : "related to (optional)"
    users         ||--o{ org_memberships    : "belongs to many orgs"
    users         ||--o{ org_staff          : "granted staff in many orgs"
    users         ||--o{ org_invite_codes   : "created many"
    users         ||--o{ org_join_requests  : "requested many"
    users         ||--o{ notifications      : "receives many"
    org_invite_codes ||--o{ org_join_requests : "redeemed via (optional)"
```

### 3. Storage

`files` is the single centralized object-storage ledger (`FileAsset` entity, see root `CLAUDE.md` convention #5) — every other domain below points into it by `fileId` instead of keeping a raw S3 key on its own row. Read access is decided by `FileAccessService.requireReadable`: the file is public, or the caller owns it, or the file is listed in `sketch_file_refs` for a sketch the caller can VIEW (or, for `RENDITION` previews, belongs to such a sketch via `sketch_render_assets`) — never key-prefix parsing. Owner-only checks (`FileService.requireOwned`/`requireOwnedByKey`) remain for callers that must stay owner-only. `org_id` is stamped once at creation from the caller's active workspace (`CurrentOrgContext`, via `FileService.registerExisting`, the single choke point for all file creation) and is nullable since not every file is necessarily created with a resolvable active-org context; storage usage rollups (`/dashboard/storage`) sum by this column.

```mermaid
erDiagram
    files {
        VARCHAR(36)       id            PK "UUID"
        VARCHAR(36)       user_id       FK "→ users.id, NOT NULL"
        VARCHAR(36)       org_id        FK "→ organizations.id, nullable"
        VARCHAR(30)       category      "ENUM FileCategory, NOT NULL"
        VARCHAR(100)      bucket        "NOT NULL"
        VARCHAR(1000)     path          "NOT NULL"
        DOUBLE            size_mb       "NOT NULL"
        VARCHAR(100)      content_type
        BOOLEAN           is_public     "NOT NULL"
        DATETIME          created_at    "NOT NULL"
        DATETIME          updated_at    "NOT NULL"
    }

    users         ||--o{ files : "owns many"
    organizations ||--o{ files : "workspace of (optional)"
```

`FileCategory.RENDITION` is system storage (derived previews): it is excluded from the usage rollups (`StorageController.EXCLUDED_CATEGORIES`) so it never counts toward a user's or workspace's storage. The category list is duplicated in the `files_category_check` DB constraint, which `V11` replaces to add it — the Java enum and that constraint must always change together.

Referenced (by `fileId`) from: `users` (avatar), `sketches`, `datasets`, `sub_datasets`, `graphs`, `protein_recent`, `published_sketches`, `export_jobs`, `icons` — see each domain's diagram below for the exact columns.

### 4. Folders & Sharing

`folder_shares`/`sketch_shares`/`resource_share_links` all funnel through one `AccessControlService` (permission ceiling, "highest grant wins" folder inheritance, `assertSharingAllowed` external-org enforcement). Every grant now revokes any existing active share for the same target first, so raising/lowering someone's permission never leaves a duplicate active row. `derived_from_share_id` is a self-referencing lineage pointer used to cascade-revoke shares that were inherited from a parent folder share; `resource_share_links` (public/org share links) deliberately does **not** cascade-revoke on link-off. `folders.org_id` is stamped once at creation from the active workspace, nullable for the same reason as `files.org_id` above — org-wide shares (`shared_with_org_id`) are resolved against the *sharer's* single active org (`CurrentOrgResolver`), not every org the owning folder happens to be scoped to.

```mermaid
erDiagram
    folders {
        VARCHAR(36)       id                PK "UUID"
        VARCHAR(255)      name              "NOT NULL"
        VARCHAR(36)       owner_user_id     FK "→ users.id, NOT NULL"
        VARCHAR(36)       parent_folder_id  FK "→ folders.id, self-referencing, nullable"
        VARCHAR(36)       org_id            FK "→ organizations.id, nullable"
        DATETIME          created_at        "NOT NULL"
        DATETIME          updated_at        "NOT NULL"
    }

    folder_shares {
        VARCHAR(36)       id                     PK "UUID"
        VARCHAR(36)       folder_id              FK "→ folders.id, NOT NULL"
        VARCHAR(36)       shared_with_user_id    FK "→ users.id, nullable"
        VARCHAR(36)       shared_with_org_id     FK "→ organizations.id, nullable"
        VARCHAR(10)       permission             "ENUM SharePermission, NOT NULL"
        VARCHAR(36)       shared_by_user_id      FK "→ users.id, NOT NULL"
        VARCHAR(36)       derived_from_share_id  FK "→ folder_shares.id, self-referencing lineage, nullable"
        DATETIME          created_at             "NOT NULL"
        DATETIME          revoked_at             "nullable — NULL = active"
        VARCHAR(36)       revoked_by_user_id     FK "→ users.id, nullable"
    }

    sketch_shares {
        VARCHAR(36)       id                     PK "UUID"
        VARCHAR(36)       sketch_id              FK "→ sketches.id, NOT NULL"
        VARCHAR(36)       shared_with_user_id    FK "→ users.id, nullable"
        VARCHAR(36)       shared_with_org_id     FK "→ organizations.id, nullable"
        VARCHAR(10)       permission             "ENUM SharePermission, NOT NULL"
        VARCHAR(36)       shared_by_user_id      FK "→ users.id, NOT NULL"
        VARCHAR(36)       derived_from_share_id  FK "→ sketch_shares.id, self-referencing lineage, nullable"
        DATETIME          created_at             "NOT NULL"
        DATETIME          revoked_at             "nullable — NULL = active"
        VARCHAR(36)       revoked_by_user_id     FK "→ users.id, nullable"
    }

    resource_share_links {
        VARCHAR(36)       id                    PK "UUID"
        VARCHAR(10)       resource_type         "'SKETCH' or 'FOLDER' — not a DB FK (polymorphic)"
        VARCHAR(36)       resource_id           "→ sketches.id or folders.id — not a DB FK (polymorphic)"
        VARCHAR(64)       token                 "UNIQUE, NOT NULL — the credential itself"
        VARCHAR(10)       permission            "ENUM SharePermission, NOT NULL"
        VARCHAR(36)       restricted_to_org_id  FK "→ organizations.id, nullable — NULL = fully public link"
        VARCHAR(36)       created_by_user_id    FK "→ users.id, NOT NULL"
        DATETIME          created_at            "NOT NULL"
        DATETIME          revoked_at            "nullable"
    }

    users   ||--o{ folders                : "owns many"
    organizations ||--o{ folders          : "workspace of (optional)"
    folders ||--o{ folders                : "parent of (subfolders)"
    folders ||--o{ folder_shares          : "has many"
    folder_shares ||--o{ folder_shares    : "derived lineage (cascading revocation)"
    sketches ||--o{ sketch_shares         : "has many"
    sketch_shares ||--o{ sketch_shares    : "derived lineage (cascading revocation)"
    users   ||--o{ resource_share_links   : "created many"
    organizations ||--o{ resource_share_links : "restricts (optional)"
```

### 5. Sketches & Publishing

`sketches.org_id` is stamped once at creation from the active workspace (nullable for the same reason noted in §3); paginated listing (`SketchRepository.findSketchesPaged`) filters by it. `published_sketches` (the public template gallery) is deliberately NOT org-scoped.

```mermaid
erDiagram
    sketches {
        VARCHAR(36)       id                 PK "UUID"
        VARCHAR(255)      name               "NOT NULL"
        VARCHAR(2000)     description
        INT               type               "NOT NULL — 1=Illustration, 3=Poster, 4=Graph"
        VARCHAR(36)       owner_user_id      FK "→ users.id, NOT NULL"
        VARCHAR(36)       folder_id          FK "→ folders.id, nullable"
        VARCHAR(36)       org_id             FK "→ organizations.id, nullable"
        VARCHAR(36)       file_id            FK "→ files.id, nullable"
        VARCHAR(36)       thumbnail_file_id  FK "→ files.id, nullable"
        DATETIME          created_at         "NOT NULL"
        DATETIME          updated_at         "NOT NULL"
    }

    sketch_meta {
        VARCHAR(36)       meta_id     PK "UUID"
        VARCHAR(36)       sketch_id   FK "→ sketches.id, NOT NULL"
        VARCHAR(255)      slide_id    "NOT NULL"
        VARCHAR(255)      slide_name  "NOT NULL"
    }

    published_sketches {
        VARCHAR(36)       id                 PK "UUID"
        VARCHAR(36)       sketch_id          FK "→ sketches.id, NOT NULL — no uniqueness enforced, a sketch may be (re)published more than once"
        VARCHAR(255)      name               "NOT NULL"
        INT               type               "NOT NULL — mirrors sketches.type at publish time"
        VARCHAR(100)      category
        VARCHAR(36)       sketch_file_id     FK "→ files.id, nullable"
        VARCHAR(36)       thumbnail_file_id  FK "→ files.id, nullable"
        VARCHAR(36)       demo_file_id       FK "→ files.id, nullable"
        DATETIME          created_at         "NOT NULL"
        DATETIME          updated_at         "NOT NULL"
    }

    sketch_revisions {
        VARCHAR(36)       id               PK "UUID"
        VARCHAR(36)       sketch_id        FK "→ sketches.id, NOT NULL, ON DELETE CASCADE"
        VARCHAR(36)       user_id          FK "→ users.id, NOT NULL — revisions are private to this user"
        VARCHAR(36)       parent_id        FK "→ sketch_revisions.id, nullable — the revision this one was based on"
        VARCHAR(80)       name             "NOT NULL"
        VARCHAR(36)       file_id          FK "→ files.id (category REVISION), NOT NULL"
        VARCHAR(64)       content_hash     "NOT NULL"
        INT               slide_count      "NOT NULL"
        VARCHAR(8)        source           "UI | MCP"
        VARCHAR(120)      source_label     "API key name for MCP"
        BOOLEAN           is_final         "at most one per sketch"
        DATETIME          created_at       "NOT NULL"
    }

    sketch_revision_base {
        VARCHAR(36)       sketch_id    PK,FK "→ sketches.id"
        VARCHAR(36)       user_id      PK,FK "→ users.id"
        VARCHAR(36)       revision_id  FK "→ sketch_revisions.id, nullable — what the working copy derives from"
    }

    published_sketch_meta {
        VARCHAR(36)       id                    PK "UUID"
        VARCHAR(36)       published_sketch_id   FK "→ published_sketches.id, NOT NULL (1:1)"
        TEXT              description
        TEXT              acknowledgements
        TEXT              references_text
    }

    published_sketch_metrics {
        VARCHAR(36)       id                    PK "UUID"
        VARCHAR(36)       published_sketch_id   FK "→ published_sketches.id, NOT NULL (1:1)"
        INT               view_count            "NOT NULL"
        INT               like_count            "NOT NULL"
        INT               usage_count           "NOT NULL"
    }

    user_published_sketches_mapping {
        VARCHAR(36)       id                    PK "UUID"
        VARCHAR(36)       user_id               FK "→ users.id, NOT NULL"
        VARCHAR(36)       sketch_id             FK "→ sketches.id, NOT NULL — the user's own copy"
        VARCHAR(36)       published_sketch_id   FK "→ published_sketches.id, NOT NULL — the template it was copied from"
    }

    users   ||--o{ sketches                          : "owns many"
    organizations ||--o{ sketches                    : "workspace of (optional)"
    folders ||--o{ sketches                          : "contains many (optional)"
    sketches ||--o{ sketch_meta                      : "has many (per-slide names)"
    sketches ||--o{ sketch_revisions                 : "has many (per user)"
    users    ||--o{ sketch_revisions                 : "saved by"
    sketch_revisions ||--o{ sketch_revisions         : "based on (parent_id)"
    sketches ||--o{ published_sketches               : "published as (0..many)"
    published_sketches ||--|| published_sketch_meta    : "has one"
    published_sketches ||--|| published_sketch_metrics : "has one"
    users               ||--o{ user_published_sketches_mapping : "copied many templates"
    published_sketches  ||--o{ user_published_sketches_mapping : "copied by many users"
    sketches             ||--o{ user_published_sketches_mapping : "copy recorded as"
```

#### Sketch file references and render assets (`V11`)

```mermaid
erDiagram
    sketch_file_refs {
        VARCHAR(36)       sketch_id    PK "FK → sketches.id, ON DELETE CASCADE"
        VARCHAR(36)       file_id      PK "FK → files.id, ON DELETE CASCADE"
        DATETIME          created_at   "NOT NULL"
    }

    sketch_render_assets {
        VARCHAR(36)       id            PK "UUID"
        VARCHAR(36)       sketch_id     FK "→ sketches.id, NOT NULL, ON DELETE CASCADE"
        VARCHAR(10)       kind          "SLIDE | GRAPH, NOT NULL (CHECK)"
        VARCHAR(255)      item_id       "slide id or graphs.id, NOT NULL"
        VARCHAR(255)      item_name
        INT               position      "slide order; null for graphs"
        VARCHAR(64)       content_hash  "hash of the source the preview was rendered from"
        VARCHAR(36)       low_file_id   FK "→ files.id, ON DELETE SET NULL"
        INT               low_width
        INT               low_height
        VARCHAR(10)       status        "PENDING | READY | FAILED, NOT NULL (CHECK)"
        VARCHAR(1000)     error
        DATETIME          created_at    "NOT NULL"
        DATETIME          updated_at    "NOT NULL"
    }

    sketches ||--o{ sketch_file_refs : "scene graph points at"
    files    ||--o{ sketch_file_refs : "is referenced by"
    sketches ||--o{ sketch_render_assets : "has previews"
    files    |o--o{ sketch_render_assets : "low-res preview"
```

- **`sketch_file_refs`** (`SketchFileRef`, composite key `SketchFileRefId`) answers "which stored files does this sketch's scene graph point at?". It is what lets people a sketch is shared with load the owner's images: `FileAccessService` allows a file when it is listed here for a sketch the caller can VIEW. Rebuilt on every scene-graph save by `SketchFileRefService` (every UUID-shaped token in the scene graph that is a real `files.id`; a new reference is only recorded when the saving user could already read the file). Unique per `(sketch_id, file_id)`; index on `file_id`. Both FKs cascade, so deleting a sketch or a file never fails on this table; "this upload is still used by N sketches" is a service-level check (`SketchFileRefService.usageCount`).
- **`sketch_revisions`** (`SketchRevision`) / **`sketch_revision_base`** are user-saved, user-private snapshots of an illustration (all slides) with lineage: each revision's `parent_id` is the revision the user's working copy was based on when it was saved; restoring moves the base. The snapshot is a `files` row of category `REVISION` (counts toward storage, own row on the Storage page), served only by `RevisionController` (EDIT access, own revisions only). `RevisionService` owns the rules (cap 100 per user per sketch, quota check, delete re-points children to the parent, the final revision can't be deleted); `SketchController.deleteSketch` deletes the snapshot files because the rows cascade but the files do not. Migration `V14`.
- **`sketch_render_assets`** (`SketchRenderAsset`) holds one low-resolution preview per slide or graph for the paginated pickers. Separate from `sketch_meta` because that table is deleted and re-inserted on every save. Unique `(sketch_id, kind, item_id)`. `low_file_id` is a `RENDITION` (system storage) file; deleting a sketch cascades the rows and `SketchController.deleteSketch` deletes the now-orphaned preview files. Schema and delete path ship first; the job that fills it is a later step.

### 6. Datasets, Graphs & Analyses

Filtering is client-side before rows go to `scisketch-utils` for plotting (root `CLAUDE.md` convention #2). Filtered graph configs create `SubData X` children under a dataset (convention #3) — `graphs.sub_dataset_id` records which sub-dataset (if any) a chart was built from. `graphs` → `graph_configs` → `graph_style_overrides` is a chain of three tables sharing one primary key (`graph_id`), each a strict 1:1 extension of the previous. `org_id` on `datasets`/`graphs`/`sub_datasets` is stamped once at creation from the active workspace for top-level `datasets`, and copied from the parent (`graph.setOrg(dataset.getOrg())`, etc.) for `graphs`/`sub_datasets` — nullable for the same reason noted in §3.

```mermaid
erDiagram
    datasets {
        VARCHAR(36)       id              PK "UUID"
        VARCHAR(255)      name            "NOT NULL"
        VARCHAR(36)       file_id         FK "→ files.id, NOT NULL"
        VARCHAR(36)       project_id      "logical grouping id, not a DB FK"
        VARCHAR(50)       table_format
        VARCHAR(36)       owner_user_id   FK "→ users.id, NOT NULL"
        VARCHAR(36)       org_id          FK "→ organizations.id, nullable"
        DATETIME          created_at      "NOT NULL"
        DATETIME          updated_at      "NOT NULL"
    }

    sub_datasets {
        VARCHAR(36)       id            PK "UUID"
        VARCHAR(36)       dataset_id    FK "→ datasets.id, NOT NULL"
        VARCHAR(255)      name          "NOT NULL"
        VARCHAR(36)       file_id       FK "→ files.id, NOT NULL"
        VARCHAR(50)       table_format
        BOOLEAN           is_internal   "NOT NULL"
        VARCHAR(36)       org_id        FK "→ organizations.id, nullable"
        DATETIME          created_at    "NOT NULL"
        DATETIME          updated_at    "NOT NULL"
    }

    sheet_column_types {
        VARCHAR(36)       id           PK "UUID"
        VARCHAR(36)       sheet_id     "logical sheet grouping id, not a DB FK"
        VARCHAR(255)      column_name  "NOT NULL"
        VARCHAR(50)       column_type  "NOT NULL"
    }

    graphs {
        VARCHAR(36)       id              PK "UUID"
        VARCHAR(255)      name            "NOT NULL"
        VARCHAR(50)       type            "NOT NULL — chart kind, e.g. bar/line/scatter"
        VARCHAR(36)       dataset_id      FK "→ datasets.id, NOT NULL"
        VARCHAR(36)       sub_dataset_id  FK "→ sub_datasets.id, nullable"
        VARCHAR(36)       image_file_id   FK "→ files.id, nullable"
        VARCHAR(36)       org_id          FK "→ organizations.id, nullable"
        DATETIME          created_at      "NOT NULL"
        DATETIME          updated_at      "NOT NULL"
    }

    graph_configs {
        VARCHAR(36)       graph_id     PK,FK "→ graphs.id, shared PK (1:1)"
        VARCHAR(255)      x_axis
        TEXT              y_axes
        VARCHAR(255)      value
        VARCHAR(255)      grouping
        VARCHAR(255)      category
        VARCHAR(50)       data_layout
    }

    graph_filters {
        VARCHAR(36)       id            PK "UUID"
        VARCHAR(36)       graph_id      FK "→ graphs.id, NOT NULL"
        VARCHAR(255)      column_name   "NOT NULL"
        VARCHAR(50)       operator      "NOT NULL"
        TEXT              filter_value
    }

    graph_style_overrides {
        VARCHAR(36)       graph_id           PK,FK "→ graph_configs.graph_id, shared PK (1:1)"
        VARCHAR(255)      title
        VARCHAR(255)      x_label
        VARCHAR(255)      y_label
        VARCHAR(255)      category_label
        VARCHAR(255)      value_label
        INT               title_font_size
        VARCHAR(50)       title_font_weight
        INT               axis_font_size
        VARCHAR(50)       axis_font_weight
        INT               tick_font_size
        VARCHAR(100)      font_family
        VARCHAR(50)       font_style
        VARCHAR(100)      selected_palette
        TEXT              colors
        VARCHAR(50)       bg_color
        VARCHAR(50)       grid_color
        VARCHAR(50)       text_color
        BOOLEAN           show_grid
        VARCHAR(50)       legend_position
    }

    analyses {
        VARCHAR(36)       id             PK "UUID"
        VARCHAR(255)      name           "NOT NULL"
        VARCHAR(100)      analysis_type  "NOT NULL"
        VARCHAR(36)       dataset_id     FK "→ datasets.id, NOT NULL"
        TEXT              source_cols
        TEXT              params
        TEXT              report
        TEXT              graph
        DATETIME          created_at     "NOT NULL"
    }

    users    ||--o{ datasets                : "owns many"
    organizations ||--o{ datasets           : "workspace of (optional)"
    datasets ||--o{ sub_datasets             : "has many (cascade, orphanRemoval)"
    datasets ||--o{ graphs                   : "has many (cascade, orphanRemoval)"
    datasets ||--o{ analyses                 : "has many"
    sub_datasets ||--o{ graphs               : "filtered from (optional)"
    graphs ||--|| graph_configs              : "has one (cascade, orphanRemoval, shared PK)"
    graph_configs ||--|| graph_style_overrides : "has one (cascade, shared PK)"
    graphs ||--o{ graph_filters              : "has many (cascade, orphanRemoval)"
```

### 7. Protein Visualization

`org_id` is stamped once at creation from the active workspace, nullable for the same reason noted in §3; the org-scoped recent-list finder (`ProteinRecentRepository.findByUserAndOrg_Id...`) filters by it.

```mermaid
erDiagram
    protein_recent {
        VARCHAR(36)       id                       PK "UUID"
        VARCHAR(36)       user_id                  FK "→ users.id, NOT NULL"
        VARCHAR(255)      pdb_id                   "NOT NULL"
        VARCHAR(500)      title
        VARCHAR(2000)     pdb_description
        VARCHAR(255)      source_type              "ENUM SourceType, NOT NULL"
        VARCHAR(255)      status                   "ENUM ProcessingStatus, NOT NULL"
        VARCHAR(2000)     style_metadata
        VARCHAR(36)       original_image_file_id   FK "→ files.id, NOT NULL"
        VARCHAR(36)       thumbnail_file_id        FK "→ files.id, nullable"
        VARCHAR(36)       icon_file_id             FK "→ files.id, nullable"
        VARCHAR(36)       pdb_file_file_id         FK "→ files.id, nullable"
        VARCHAR(36)       org_id                   FK "→ organizations.id, nullable"
        DATETIME          created_at               "NOT NULL"
        DATETIME          updated_at
    }

    users         ||--o{ protein_recent : "has many"
    organizations ||--o{ protein_recent : "workspace of (optional)"
```

### 8. Icon Library

```mermaid
erDiagram
    icon_categories {
        VARCHAR(50)       slug        PK "natural key"
        VARCHAR(255)      name        "NOT NULL"
        INT               sort_order  "NOT NULL"
    }

    icon_subcategories {
        VARCHAR(36)       id             PK "UUID"
        VARCHAR(50)       category_slug  "logical reference to icon_categories.slug, not a DB FK"
        VARCHAR(50)       slug           "NOT NULL"
        VARCHAR(255)      name           "NOT NULL"
        INT               sort_order     "NOT NULL"
    }

    icons {
        VARCHAR(36)       id                PK "UUID"
        VARCHAR(36)       file_id           FK "→ files.id, UNIQUE, NOT NULL (1:1)"
        VARCHAR(80)       asset_slug        "NOT NULL"
        VARCHAR(255)      canonical_name    "NOT NULL"
        VARCHAR(50)       category_slug     "logical reference to icon_categories.slug, not a DB FK"
        VARCHAR(50)       subcategory_slug  "logical reference to icon_subcategories.slug, not a DB FK, nullable"
        VARCHAR(80)       variant
        DATETIME          created_at        "NOT NULL"
        DATETIME          updated_at        "NOT NULL"
    }

    icon_tags {
        VARCHAR(36)       id                PK "UUID"
        VARCHAR(36)       icon_id           FK "→ icons.id, NOT NULL"
        VARCHAR(50)       category_slug     "NOT NULL, logical reference"
        VARCHAR(50)       subcategory_slug  "logical reference, nullable"
    }

    icon_parts {
        VARCHAR(36)       id          PK "UUID"
        VARCHAR(36)       icon_id     FK "→ icons.id, NOT NULL"
        VARCHAR(120)      node_id     "NOT NULL — target SVG node id"
        VARCHAR(80)       part_slug   "NOT NULL"
        VARCHAR(120)      part_name   "NOT NULL"
        INT               sort_order  "NOT NULL"
    }

    icons ||--o{ icon_tags   : "tagged by many"
    icons ||--o{ icon_parts  : "decomposed into many (per-SVG-node styling)"
```

`files ||--|| icons` (one file backs exactly one published icon — see the Storage diagram).

### 9. Exports

Completed exports auto-delete ~30 minutes after completion (`ExportCleanupService`, root `CLAUDE.md` convention #5).

```mermaid
erDiagram
    export_jobs {
        VARCHAR(36)       id                PK "UUID"
        VARCHAR(36)       sketch_id         FK "→ sketches.id, NOT NULL"
        VARCHAR(36)       user_id           FK "→ users.id, NOT NULL"
        VARCHAR(50)       status            "NOT NULL — PENDING | RUNNING | COMPLETED | FAILED"
        VARCHAR(10)       format            "NOT NULL — pdf | pptx"
        INT               export_dpi
        VARCHAR(50)       color_space
        VARCHAR(10)       img_format
        DOUBLE            pdf_quality
        VARCHAR(1000)     file_url
        VARCHAR(36)       result_file_id    FK "→ files.id, nullable"
        VARCHAR(255)      result_filename
        VARCHAR(100)      content_type
        VARCHAR(2000)     error_message
        VARCHAR(20)       destination       "NOT NULL, default 'DOWNLOAD' — 'DOWNLOAD' or a CloudProvider name (e.g. 'GOOGLE_DRIVE'); plain string, not @Enumerated"
        VARCHAR(255)      cloud_folder_id   "the destination folder at time of delivery — not a DB FK to cloud_export_targets"
        VARCHAR(255)      cloud_folder_name
        VARCHAR(1000)     external_file_url "the delivered file's URL at the cloud provider, when destination is not DOWNLOAD"
        VARCHAR(50)       cloud_error_code
        DATETIME          created_at        "NOT NULL"
        DATETIME          started_at
        DATETIME          completed_at
        DATETIME          updated_at        "NOT NULL"
    }

    sketches ||--o{ export_jobs : "exported many times"
    users    ||--o{ export_jobs : "requested many"
```

`files ||--o| export_jobs` (one export job produces at most one result file — see the Storage diagram). `destination`/`cloud_folder_id`/`cloud_folder_name`/`external_file_url`/`cloud_error_code` record where a *cloud* delivery went at the time it happened — they are a point-in-time snapshot, not a DB FK to `cloud_export_targets` below, so they stay correct even if the remembered target is later repointed.

### 10. Cloud Export Destinations

Google Drive / OneDrive export delivery is Spring-mediated end-to-end (root `CLAUDE.md` convention #8) — connections, encrypted tokens, and the remembered per-format delivery target all live here; the client only picks a folder and polls. Provider tokens are stored AES-256-GCM encrypted at rest and never returned by any API. Both tables cascade-delete with their owning `users`/`sketches` row so neither can be orphaned.

```mermaid
erDiagram
    cloud_storage_connections {
        VARCHAR(36)       id                   PK "UUID"
        VARCHAR(36)       user_id              FK "→ users.id, NOT NULL, ON DELETE CASCADE — UNIQUE with provider (one connection per user+provider)"
        VARCHAR(20)       provider             "ENUM CloudProvider, NOT NULL"
        VARCHAR(255)      account_email        "display-only — never assume it's the login identity"
        TEXT              access_token_enc     "AES-256-GCM encrypted, never returned by any API"
        TEXT              refresh_token_enc    "AES-256-GCM encrypted, never returned by any API"
        VARCHAR(1000)     scope
        DATETIME          expires_at
        BOOLEAN           preferred_for_slides "NOT NULL, default false — at most one true per user, enforced in service, not DB"
        DATETIME          created_at           "NOT NULL"
        DATETIME          updated_at           "NOT NULL"
    }

    cloud_export_targets {
        VARCHAR(36)       id                 PK "UUID"
        VARCHAR(36)       sketch_id          FK "→ sketches.id, NOT NULL, ON DELETE CASCADE — UNIQUE with user_id+provider+format"
        VARCHAR(36)       user_id            FK "→ users.id, NOT NULL, ON DELETE CASCADE"
        VARCHAR(20)       provider           "ENUM CloudProvider, NOT NULL"
        VARCHAR(10)       format             "NOT NULL — pdf | pptx"
        VARCHAR(255)      cloud_folder_id    "NOT NULL"
        VARCHAR(255)      cloud_folder_name
        VARCHAR(255)      cloud_file_id      "the delivered file, once one exists — lets a repeat export overwrite instead of duplicating"
        VARCHAR(255)      cloud_file_name
        DATETIME          created_at         "NOT NULL"
        DATETIME          updated_at         "NOT NULL"
    }

    users    ||--o{ cloud_storage_connections : "connects many providers"
    users    ||--o{ cloud_export_targets      : "has many remembered targets"
    sketches ||--o{ cloud_export_targets      : "has many remembered targets (per user, provider, format)"
```

`cloud_storage_connections` and `cloud_export_targets` are not DB-linked to each other or to `export_jobs` — the connection is looked up by `(user_id, provider)` and the target by `(sketch_id, user_id, provider, format)` at delivery time, so each stays valid independently of any particular export run.

### 11. OAuth (connected apps)

Lets an app that is not the SciSketch website (the browser extension, claude.ai, ChatGPT, Perplexity, Claude Code) ask a signed-in user for permission and receive a revocable key limited to what was approved. The app never sees a password. Design and decisions: [`docs/notes-feature/OAUTH_PLAN.md`](../docs/notes-feature/OAUTH_PLAN.md) (workspace root); reference: root `DOCUMENTATION.md` §15 and `CLAUDE.md` convention #14. Added in migration `V15__oauth.sql`.

**The one idea to remember: an approved app is a row in `api_tokens` with `kind = 'OAUTH'`** (called a *grant*). It is the same `sk_sci_…` key, scope list, workspace pin, audit trail and revocation as a personal access token, so `ApiTokenAuthFilter` and `@TokenScope` are unchanged and there is no second token store. On such a row `expires_at` is the access token's expiry (60 minutes); the refresh token has its own expiry (`refresh_expires_at`, 30 days, absolute cap 90).

#### The flow

Part 1: the app gets the user's approval and receives a one-time code.

![OAuth flow, part 1: getting approved](docs/oauth/oauth-flow-1-approval.svg)

| Step | What happens | Where in the code |
|---|---|---|
| 1 | The app opens the consent page with its `client_id`, `redirect_uri`, requested `scope`, a PKCE `code_challenge` and a random `state`. The page is part of the web app (`/oauth/authorize`); a signed-out user logs in first and comes back to it. | web app, `features/oauth` |
| 2–3 | The page asks the server to check the request and gets back the app's name, the permissions it may be given and the user's workspaces. | `OAuthConsentController.info` → `OAuthService.validate` |
| (user) | The user ticks or unticks permissions, picks a workspace, clicks Allow or Cancel. | web app |
| 4–5 | The page sends the decision. The server freezes it into a one-time code (stored hashed, valid 60 s) and returns the address to send the browser to. | `OAuthConsentController.authorize` → `OAuthService.issueCode` |
| 6 | The browser is redirected to the app's registered address with `code`, `state` and `iss`. | `OAuthService.redirectUrl` |

Part 2: the app swaps the code for tokens, uses them, and renews them.

![OAuth flow, part 2: getting and using tokens](docs/oauth/oauth-flow-2-tokens.svg)

| Step | What happens | Where in the code |
|---|---|---|
| 7–9 | The app sends the code plus its PKCE verifier to `POST /oauth/token`. The server checks everything, burns the code, saves the grant and returns an access token (60 min) and a refresh token (30 days). | `OAuthController.token` → `OAuthService.exchangeCode` |
| 10–11 | The app calls `/mcp` with `Authorization: Bearer <access token>`. The normal token filter looks the row up and enforces its scopes and workspace. | `ApiTokenAuthFilter`, `TokenScopeResolver` (unchanged) |
| 12–13 | When the access token expires the app sends the refresh token. The server returns a new pair and the old refresh token stops working. | `OAuthService.refresh` |

If `/mcp` is called without a valid token, the 401 carries `WWW-Authenticate: Bearer resource_metadata="…"` (`McpChallengeFilter`). That pointer is how claude.ai and Claude Code discover the discovery documents, register themselves (`POST /oauth/register`) and start step 1.

#### Tables

```mermaid
erDiagram
    oauth_clients {
        VARCHAR(64)       client_id        PK "scisketch-extension (built in) or scic_… (self-registered)"
        VARCHAR(100)      client_name      "NOT NULL — shown on the consent screen"
        VARCHAR(2500)     redirect_uris    "NOT NULL — space-separated, exact match (loopback hosts match on any port)"
        VARCHAR(10)       registration     "NOT NULL — STATIC | DYNAMIC"
        VARCHAR(1000)     max_scopes       "NOT NULL — ceiling on what this app may ever be granted"
        DATETIME          created_at       "NOT NULL"
        DATETIME          last_used_at     "set when a user approves; never-approved DYNAMIC clients are purged after 7 days"
    }

    oauth_auth_codes {
        VARCHAR(64)       code_hash        PK "SHA-256 of the code — the code itself is never stored"
        VARCHAR(64)       client_id        FK "→ oauth_clients.client_id, ON DELETE CASCADE"
        VARCHAR(36)       user_id          FK "→ users.id"
        VARCHAR(36)       org_id           FK "→ organizations.id — the workspace the user picked"
        VARCHAR(1000)     scopes           "NOT NULL — what the user actually approved"
        VARCHAR(600)      redirect_uri     "NOT NULL — must match again at the token endpoint"
        VARCHAR(128)      code_challenge   "NOT NULL — PKCE (S256)"
        VARCHAR(300)      resource         "the /mcp URL the app asked for, if it said"
        DATETIME          expires_at       "NOT NULL — 60 seconds after approval"
        DATETIME          used_at          "set atomically on first use; a second use means the code leaked"
        VARCHAR(36)       issued_token_id  "the api_tokens row made from this code, so a replay can revoke it"
    }

    api_tokens {
        VARCHAR(10)       kind                "NOT NULL, default PAT — PAT | OAUTH (new in V15)"
        VARCHAR(64)       client_id           FK "→ oauth_clients.client_id, ON DELETE SET NULL — OAUTH only"
        VARCHAR(64)       refresh_hash        "SHA-256 of the current refresh token, unique when set"
        VARCHAR(64)       prev_refresh_hash   "the refresh token it replaced — reuse of it means theft"
        DATETIME          refresh_expires_at  "30 days from the last refresh, capped 90 days after creation"
        DATETIME          refresh_rotated_at  "when the refresh token was last swapped"
    }

    oauth_clients ||--o{ oauth_auth_codes : "receives many"
    oauth_clients ||--o{ api_tokens       : "owns many grants"
    users         ||--o{ oauth_auth_codes : "approves many"
    organizations ||--o{ oauth_auth_codes : "workspace of"
```

`api_tokens` is shown with only the columns V15 added; its existing columns (`id`, `user_id`, `org_id`, `name`, `token_hash`, `token_prefix`, `scopes`, `created_at`, `expires_at`, `last_used_at`, `last_used_ip`, `revoked_at`) are unchanged. For an `OAUTH` row, `name` is the app's name and `expires_at` is the access token's expiry.

#### Endpoints

| Endpoint | Who calls it | Notes |
|---|---|---|
| `GET /.well-known/oauth-protected-resource[/**]`, `GET /.well-known/oauth-authorization-server[/**]` | apps (public) | Discovery documents (RFC 9728, RFC 8414). |
| `POST /oauth/register` | apps (public) | Dynamic client registration (RFC 7591): public clients only, `https` or loopback `http` redirect URIs, 20 per hour per address. |
| `GET /oauth/v1/authorize-info`, `POST /oauth/v1/authorize` | the consent page | Need the logged-in session cookie **and** the `X-Requested-With` header. API tokens are blocked from `/oauth/`. |
| `POST /oauth/token` | apps (public) | `authorization_code` and `refresh_token` grants. Errors use the RFC 6749 codes (`invalid_grant`, `invalid_client`, …). |
| `POST /oauth/revoke` | apps (public) | RFC 7009; unknown tokens are accepted silently. |
| `GET /accounts/v1/tokens` | Account settings | Now returns `{tokens, apps}`; disconnecting an app uses the existing `DELETE /accounts/v1/tokens/{id}`. |

#### Rules the code enforces

- **PKCE `S256` is mandatory**; `plain` is refused. The verifier is checked in constant time (`Pkce`).
- **Codes are single-use and live 60 seconds.** A replayed code is refused and revokes the token it produced.
- **Redirect URIs match exactly** (`OAuthRedirects`). The server never redirects to an unregistered address: errors found before the app and address are verified are shown on the consent page, not redirected.
- **Refresh tokens rotate on every use.** Reusing a replaced one more than 10 seconds after the swap revokes the whole grant; within 10 seconds it is only refused (the lost-response case).
- **Delete scopes can never be granted through OAuth** (`OAuthService.GRANTABLE_SCOPES`), and the user can untick any permission on the consent screen.
- **A grant is pinned to one workspace.** Leaving the workspace or changing the password kills it (the existing `ownerStillInOrg` and `revokeAllForUser`).
- **`/oauth/` is on the token hard-deny list**, so an app can never approve another app. The cookie-CSRF filter exempts only `/oauth/token`, `/oauth/register` and `/oauth/revoke`.
- **Cleanup** (`OAuthCleanupService`, hourly): expired codes, grants dead for 30 days, and self-registered clients nobody approved within 7 days.

#### Configuration

| Setting (env) | Default | Meaning |
|---|---|---|
| `oauth.issuer` (`OAUTH_ISSUER`) | `http://localhost:8080` | Public base of the API as apps reach it. The MCP URL is `{issuer}/mcp` and an app's `resource` must equal it. In production this is the web origin. |
| `oauth.authorization-url` (`OAUTH_AUTHORIZATION_URL`) | `http://localhost:3000/oauth/authorize` | The consent page. |
| `oauth.extension-redirect-uris` (`OAUTH_EXTENSION_REDIRECT_URIS`) | empty | Redirect address(es) of the built-in `scisketch-extension` client, e.g. `https://<extension-id>.chromiumapp.org/cb`. Empty means the extension cannot sign in. |
| `oauth.extension-scopes` (`OAUTH_EXTENSION_SCOPES`) | `profile:read` | Ceiling for the extension's permissions. |
| `oauth.access-token-minutes` / `refresh-token-days` / `refresh-max-days` / `code-seconds` | 60 / 30 / 90 / 60 | Lifetimes. |
| `oauth.register-per-hour` | 20 | Registrations per client address per hour. |

#### Code and tests

| Part | Files |
|---|---|
| Entities and repositories | `OAuthClient`, `OAuthAuthCode`, the new fields on `ApiToken`, `OAuthClientRepository`, `OAuthAuthCodeRepository`, `ApiTokenRepository` |
| Logic | `service/OAuthService`, `service/OAuthCleanupService` |
| Endpoints | `controller/oauth/` (`OAuthController`, `OAuthConsentController`, `OAuthMetadataController`), `filter/McpChallengeFilter` |
| Helpers | `security/oauth/` (`Pkce`, `OAuthRedirects`, `OAuthRateLimiter`, `OAuthProperties`, `OAuthException`, `OAuthBootstrap`) |
| Tests | `OAuthWebTest` (23 tests through the real filter chain against a real Postgres; run with `./mvnw test -Dtest=OAuthWebTest`) |

### 12. Notes

What a researcher collects while reading (selections, links, papers, AI answers, their own text) and groups into **notebooks**, so an assistant can build a cited figure from one. Private to the saver; added in `V16__notes.sql`. Design: [`docs/notes-feature/NOTES_DESIGN.md`](../docs/notes-feature/NOTES_DESIGN.md); reference: root `DOCUMENTATION.md` §16.

```mermaid
erDiagram
    note_notebooks {
        VARCHAR(36)   id            PK "UUID"
        VARCHAR(36)   user_id       FK "→ users.id, NOT NULL, ON DELETE CASCADE"
        VARCHAR(36)   org_id        FK "→ organizations.id, nullable — workspace it was made in"
        VARCHAR(100)  name          "NOT NULL — unique per user, case-insensitive"
        VARCHAR(500)  description
        VARCHAR(9)    color
        BOOLEAN       archived      "NOT NULL, default false"
        BIGINT        version       "optimistic lock; shown to agents as the notebook's etag"
    }

    notes {
        VARCHAR(36)   id                PK "UUID"
        VARCHAR(36)   user_id           FK "→ users.id, NOT NULL, ON DELETE CASCADE"
        VARCHAR(12)   kind              "NOT NULL — TEXT LINK ARTICLE IMAGE FILE TABLE AI_ANSWER PAPER PROTEIN OWN (DB CHECK)"
        VARCHAR(300)  title
        TEXT          body_md           "cleaned markdown, never HTML, at most 200,000 characters"
        VARCHAR(400)  excerpt           "first ~300 characters, for digests"
        VARCHAR(1000) summary           "written by the user's own agent, never by SciSketch"
        VARCHAR(300)  why_saved
        VARCHAR(2000) source_url        "canonical: tracking parameters, fragment and credentials removed"
        VARCHAR(255)  source_domain
        TEXT          source_meta       "JSON, whitelisted keys only (doi, authors, journal, year, pageTitle, ...)"
        VARCHAR(36)   file_id           FK "→ files.id ON DELETE SET NULL — a NOTE_FILE (the PDF of a FILE note, deleted with the note) or an UPLOAD of the user: a picture added through POST /notes/v1/capture/image (chosen, dropped or pasted in the web app or the extension) or one they already had"
        VARCHAR(16)   captured_via      "NOT NULL — WEB_APP EXTENSION EXT_AI_BUTTON MCP IMPORT (DB CHECK)"
        BOOLEAN       verbatim          "NOT NULL, default true; false when an agent re-typed it or it was edited"
        VARCHAR(64)   client_capture_id "idempotency key; unique per user when set"
        VARCHAR(64)   content_hash      "NOT NULL — unique per user: saving the same content again returns the existing note"
        BOOLEAN       pinned
        VARCHAR(600)  tags              "lower-case, comma separated"
        TSVECTOR      tsv               "GENERATED from title, body and why_saved; GIN indexed; not mapped by JPA"
    }

    notebook_notes {
        VARCHAR(36)   notebook_id  PK "→ note_notebooks.id, ON DELETE CASCADE"
        VARCHAR(36)   note_id      PK "→ notes.id, ON DELETE CASCADE"
        INTEGER       position
    }

    sketch_note_refs {
        VARCHAR(36)   id          PK "UUID"
        VARCHAR(36)   sketch_id   FK "→ sketches.id, NOT NULL, ON DELETE CASCADE"
        VARCHAR(36)   note_id     FK "→ notes.id, ON DELETE SET NULL — the citation survives the note"
        VARCHAR(100)  slide_id
        TEXT          citation    "frozen snapshot: title, pageTitle, url, authors, year, doi — never the note text"
        VARCHAR(36)   created_by  FK "→ users.id"
    }

    users          ||--o{ note_notebooks    : "owns"
    users          ||--o{ notes             : "owns"
    note_notebooks ||--o{ notebook_notes    : "groups"
    notes          ||--o{ notebook_notes    : "sits in several notebooks"
    sketches       ||--o{ sketch_note_refs  : "cites"
    notes          ||--o{ sketch_note_refs  : "fed"
```

**Rules the code enforces** (`NoteService`, one place for REST and MCP): everything is scoped to the owner (another user's note or notebook is a 404); text is cleaned on the way in (control, zero-width and bidirectional-override characters removed; only `http(s)` links, tracking parameters and credentials dropped); capture is idempotent (`client_capture_id`) and de-duplicated (`content_hash`); caps of 5,000 notes and 200 notebooks per user; an `IMAGE` note must point at an image the caller already owns.

**Permissions** (`ApiScope`): `notes:capture` is append-only (add a note, list notebook *names*; the browser extension holds only this), `notes:read`, `notes:write` (includes read and capture), `notes:delete` (separate, never in a preset). REST: `/notes/v1/*` (`NoteController`); MCP: `NotesMcpTools`, `NotesGuideMcpTools`. Tests: `NoteWebTest` (22), plus `McpEndpointWebTest.notesToolsRunCleanlyOnMinimalInput`.

---

### Cross-domain relationships

Relationships that span two of the diagrams above (both endpoints already shown in their own group; listed once more here for a complete picture):

| From | To | Notes |
|---|---|---|
| `users` | `files` | Owns many (Storage §3) |
| `users` | `folders`, `sketches`, `datasets`, `protein_recent`, `export_jobs`, `resource_share_links` | Owns/created many |
| `users` | `user_session_state` | Has one — global sessionVersion revocation counter (Identity & Auth §1) |
| `users` | `user_preferences` | Has one (optional — created lazily on first save) (Identity & Auth §1) |
| `organizations` | `folder_shares`, `sketch_shares`, `resource_share_links` | Org-wide share target / link restriction |
| `organizations` | `files`, `folders`, `sketches`, `datasets`, `graphs`, `sub_datasets`, `protein_recent` | Workspace of (optional — `org_id` stamped from the active workspace at creation, nullable since not every row is created with a resolvable active-org context) |
| `folders` | `sketches` | Contains many (optional — a sketch may live outside any folder) |
| `sketches` | `sketch_shares`, `export_jobs`, `published_sketches`, `cloud_export_targets` | Has many |
| `users` | `cloud_storage_connections`, `cloud_export_targets` | Connects/has many (Cloud Export Destinations §10) |
| `oauth_clients` | `oauth_auth_codes`, `api_tokens` | Has many (OAuth §11) — an approved app is an `api_tokens` row of kind `OAUTH` |
| `note_notebooks` | `notebook_notes`, `notes` | Groups notes; a note can sit in several notebooks (Notes §12) |
| `notes` | `files`, `sketch_note_refs` | An image note points at an uploaded file; a sketch cites notes through frozen citations |
| `files` | `users` (avatar), `sketch_file_refs`, `sketch_render_assets`, `sketches`, `datasets`, `sub_datasets`, `graphs`, `protein_recent`, `published_sketches`, `export_jobs`, `icons` | Backing object storage, via `fileId` |

### Enums

| Enum | Used In | Values |
|---|---|---|
| `AuthProvider` | `user_identities.provider` | `MANUAL`, `GOOGLE`, `MICROSOFT` |
| `ProcessingStatus` | `protein_recent.status` | `PENDING`, `PROCESSING`, `COMPLETED`, `FAILED` |
| `SourceType` | `protein_recent.source_type` | `PDB_SEARCH`, `FILE_UPLOAD` |
| `SharePermission` | `folder_shares.permission`, `sketch_shares.permission`, `resource_share_links.permission` | `VIEW`, `EDIT` (ordinal order matters — the permission ceiling and folder-inheritance "highest grant wins" rule both compare against it) |
| `MembershipRole` | `org_memberships.role` | `OWNER`, `ADMIN`, `MEMBER` |
| `MembershipStatus` | `org_memberships.status` | `REQUESTED`, `INVITED`, `ACTIVE`, `SUSPENDED`, `REMOVED` |
| `JoinRequestStatus` | `org_join_requests.status` | `PENDING`, `APPROVED`, `REJECTED` |
| `NotificationType` | `notifications.type` | `ORG_JOIN_REQUEST`, `ORG_JOIN_APPROVED`, `ORG_JOIN_REJECTED`, `ORG_MEMBER_REMOVED`, `ORG_MEMBER_LEFT` |
| `FileCategory` | `files.category` | `SKETCH`, `DATASET`, `GRAPH`, `PROTEIN`, `PUBLISHED_TEMPLATE`, `UPLOAD`, `EXPORT`, `ICON`, `SYSTEM_USAGE`, `RENDITION` |
| `RenderAssetKind` | `sketch_render_assets.kind` | `SLIDE`, `GRAPH` |
| `RenderAssetStatus` | `sketch_render_assets.status` | `PENDING`, `READY`, `FAILED` |
| `CloudProvider` | `cloud_storage_connections.provider`, `cloud_export_targets.provider` | `GOOGLE_DRIVE`, `ONEDRIVE` |

Three plain (non-`@Enumerated`) string columns also carry a fixed vocabulary, set by application code rather than JPA: `export_jobs.status` (`PENDING`/`RUNNING`/`COMPLETED`/`FAILED`), `export_jobs.format` (`pdf`/`pptx`), and `export_jobs.destination` (`DOWNLOAD` or a `CloudProvider` name, e.g. `GOOGLE_DRIVE`). `sketches.type`/`published_sketches.type` are plain integers (`1`=Illustration, `3`=Poster, `4`=Graph), not a mapped enum. `user_preferences.language` is likewise a plain integer, matching `Language`'s numeric codes rather than a mapped enum.
