# SciSketch Server

Spring Boot backend for SciSketch — a scientific illustration and protein visualization platform.

---

## Database ER Diagram

> **Tables** (37): `users`, `password_credentials`, `user_identities`, `revoked_tokens`, `user_session_state`, `organizations`, `org_memberships`, `org_staff`, `org_invite_codes`, `org_join_requests`, `notifications`, `files`, `folders`, `folder_shares`, `sketch_shares`, `resource_share_links`, `sketches`, `sketch_meta`, `published_sketches`, `published_sketch_meta`, `published_sketch_metrics`, `user_published_sketches_mapping`, `datasets`, `sub_datasets`, `sheet_column_types`, `graphs`, `graph_configs`, `graph_filters`, `graph_style_overrides`, `analyses`, `protein_recent`, `icons`, `icon_categories`, `icon_subcategories`, `icon_tags`, `icon_parts`, `export_jobs`
> **Enums** (stored as strings via `@Enumerated(EnumType.STRING)`): `AuthProvider`, `ProcessingStatus`, `SourceType`, `SharePermission`, `MembershipRole`, `MembershipStatus`, `JoinRequestStatus`, `NotificationType`, `FileCategory`
>
> Only `V1`–`V13` of the schema are Flyway-managed (`src/main/resources/db/migration/`); most tables below were added since via Hibernate `ddl-auto=update` in dev and have no migration file yet — see the root `CLAUDE.md` note on Flyway (prod) vs `ddl-auto=update` (dev). The diagram below reflects the actual current schema, grouped by domain to stay readable; cross-domain relationships are called out under each group and in "Cross-domain relationships" at the end.

### 1. Identity & Auth

```mermaid
erDiagram
    users {
        VARCHAR(36)       id                 PK "UUID"
        VARCHAR(320)      email              "UNIQUE, NOT NULL"
        VARCHAR(120)      display_name       "NOT NULL"
        VARCHAR(255)      profile_image_url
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

    users ||--o| password_credentials  : "has one (optional — MANUAL auth only)"
    users ||--o{ user_identities       : "has many"
    users ||--o| user_session_state    : "has one"
```

`session_version` moved out of `users` into its own `user_session_state` table (mirrors `password_credentials`'s shared-PK 1:1 shape) — a coarse, blunt per-user revocation counter checked against the live DB value on every authenticated request (`SecurityFilter`), incremented only by `AuthService.logout`. `revoked_tokens` is a separate, finer-grained mechanism: a pure blocklist (only revoked tokens ever get a row, keyed on the JWT's `jti` claim) used specifically to kill one superseded token (e.g. on workspace switch) without affecting any other session for that user. `RevokedTokenCleanupService` purges expired rows hourly.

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
        VARCHAR(500)      message               "NOT NULL"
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

`files` is the single centralized object-storage ledger (`FileAsset` entity, see root `CLAUDE.md` convention #5) — every other domain below points into it by `fileId` instead of keeping a raw S3 key on its own row. Ownership/read access is `file.user` or `file.is_public`, not key-prefix parsing. `org_id` is stamped once at creation from the caller's active workspace (`CurrentOrgContext`, via `FileService.registerExisting`, the single choke point for all file creation) and is nullable only because of the `ddl-auto=update` limitation on adding a NOT NULL column to an existing table — not by design; storage usage rollups (`/dashboard/storage`) sum by this column.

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

Referenced (by `fileId`) from: `sketches`, `datasets`, `sub_datasets`, `graphs`, `protein_recent`, `published_sketches`, `export_jobs`, `icons` — see each domain's diagram below for the exact columns.

### 4. Folders & Sharing

`folder_shares`/`sketch_shares`/`resource_share_links` all funnel through one `AccessControlService` (permission ceiling, "highest grant wins" folder inheritance, `assertSharingAllowed` external-org enforcement). Every grant now revokes any existing active share for the same target first, so raising/lowering someone's permission never leaves a duplicate active row. `derived_from_share_id` is a self-referencing lineage pointer used to cascade-revoke shares that were inherited from a parent folder share; `resource_share_links` (public/org share links) deliberately does **not** cascade-revoke on link-off. `folders.org_id` is stamped once at creation from the active workspace, nullable only for the same `ddl-auto=update` reason as `files.org_id` above — org-wide shares (`shared_with_org_id`) are resolved against the *sharer's* single active org (`CurrentOrgResolver`), not every org the owning folder happens to be scoped to.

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

`sketches.org_id` is stamped once at creation from the active workspace (nullable only for the `ddl-auto=update` reason noted in §3); paginated listing (`SketchRepository.findSketchesPaged`) filters by it. `published_sketches` (the public template gallery) is deliberately NOT org-scoped.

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
    sketches ||--o{ published_sketches               : "published as (0..many)"
    published_sketches ||--|| published_sketch_meta    : "has one"
    published_sketches ||--|| published_sketch_metrics : "has one"
    users               ||--o{ user_published_sketches_mapping : "copied many templates"
    published_sketches  ||--o{ user_published_sketches_mapping : "copied by many users"
    sketches             ||--o{ user_published_sketches_mapping : "copy recorded as"
```

### 6. Datasets, Graphs & Analyses

Filtering is client-side before rows go to `scisketch-utils` for plotting (root `CLAUDE.md` convention #2). Filtered graph configs create `SubData X` children under a dataset (convention #3) — `graphs.sub_dataset_id` records which sub-dataset (if any) a chart was built from. `graphs` → `graph_configs` → `graph_style_overrides` is a chain of three tables sharing one primary key (`graph_id`), each a strict 1:1 extension of the previous. `org_id` on `datasets`/`graphs`/`sub_datasets` is stamped once at creation from the active workspace for top-level `datasets`, and copied from the parent (`graph.setOrg(dataset.getOrg())`, etc.) for `graphs`/`sub_datasets` — nullable only for the `ddl-auto=update` reason noted in §3.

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

`org_id` is stamped once at creation from the active workspace, nullable only for the `ddl-auto=update` reason noted in §3; the org-scoped recent-list finder (`ProteinRecentRepository.findByUserAndOrg_Id...`) filters by it.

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
        DATETIME          created_at        "NOT NULL"
        DATETIME          started_at
        DATETIME          completed_at
        DATETIME          updated_at        "NOT NULL"
    }

    sketches ||--o{ export_jobs : "exported many times"
    users    ||--o{ export_jobs : "requested many"
```

`files ||--o| export_jobs` (one export job produces at most one result file — see the Storage diagram).

---

### Cross-domain relationships

Relationships that span two of the diagrams above (both endpoints already shown in their own group; listed once more here for a complete picture):

| From | To | Notes |
|---|---|---|
| `users` | `files` | Owns many (Storage §3) |
| `users` | `folders`, `sketches`, `datasets`, `protein_recent`, `export_jobs`, `resource_share_links` | Owns/created many |
| `users` | `user_session_state` | Has one — global sessionVersion revocation counter (Identity & Auth §1) |
| `organizations` | `folder_shares`, `sketch_shares`, `resource_share_links` | Org-wide share target / link restriction |
| `organizations` | `files`, `folders`, `sketches`, `datasets`, `graphs`, `sub_datasets`, `protein_recent` | Workspace of (optional — `org_id` stamped from the active workspace at creation, nullable only due to `ddl-auto=update`) |
| `folders` | `sketches` | Contains many (optional — a sketch may live outside any folder) |
| `sketches` | `sketch_shares`, `export_jobs`, `published_sketches` | Has many |
| `files` | `sketches`, `datasets`, `sub_datasets`, `graphs`, `protein_recent`, `published_sketches`, `export_jobs`, `icons` | Backing object storage, via `fileId` |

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
| `NotificationType` | `notifications.type` | `ORG_JOIN_REQUEST`, `ORG_JOIN_APPROVED`, `ORG_JOIN_REJECTED` |
| `FileCategory` | `files.category` | `SKETCH`, `DATASET`, `GRAPH`, `PROTEIN`, `PUBLISHED_TEMPLATE`, `UPLOAD`, `EXPORT`, `ICON` |

Two plain (non-`@Enumerated`) string columns also carry a fixed vocabulary, set by application code rather than JPA: `export_jobs.status` (`PENDING`/`RUNNING`/`COMPLETED`/`FAILED`) and `export_jobs.format` (`pdf`/`pptx`). `sketches.type`/`published_sketches.type` are plain integers (`1`=Illustration, `3`=Poster, `4`=Graph), not a mapped enum.
