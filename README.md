# SciSketch Server

Spring Boot backend for SciSketch — a scientific illustration and protein visualization platform.

---

## Database ER Diagram

> **Tables**: `users`, `password_credentials`, `user_identities`, `illustrations`, `protein_recent`, `datasets`, `analyses`
> **Enums** (stored as strings): `AuthProvider`, `ProcessingStatus`, `SourceType`

```mermaid
erDiagram
    users {
        VARCHAR(36)       id              PK "UUID"
        VARCHAR(320)      email           "UNIQUE, NOT NULL"
        VARCHAR(120)      display_name    "NOT NULL"
        TEXT              profile_image_url
        INT               session_version "NOT NULL, default 0"
        DATETIME          created_at      "NOT NULL"
        DATETIME          updated_at      "NOT NULL"
        DATETIME          last_login_at
    }

    password_credentials {
        VARCHAR(36)       user_id         PK,FK "→ users.id"
        VARCHAR(120)      password_hash   "NOT NULL"
        DATETIME          created_at      "NOT NULL"
        DATETIME          updated_at      "NOT NULL"
    }

    user_identities {
        VARCHAR(36)       id              PK "UUID"
        VARCHAR(36)       user_id         FK  "→ users.id, NOT NULL"
        VARCHAR(20)       provider        "ENUM AuthProvider, NOT NULL"
        VARCHAR(255)      provider_user_id "NOT NULL"
        VARCHAR(320)      provider_email
        DATETIME          created_at      "NOT NULL"
        DATETIME          updated_at      "NOT NULL"
        DATETIME          last_login_at
    }

    illustrations {
        VARCHAR(36)       id              PK "UUID"
        VARCHAR(36)       owner_user_id   FK  "→ users.id, NOT NULL"
        VARCHAR(255)      name            "NOT NULL"
        VARCHAR(2000)     description
        TEXT              s3_key
        DATETIME          created_at      "NOT NULL"
        DATETIME          updated_at      "NOT NULL"
    }

    protein_recent {
        VARCHAR(36)       id              PK  "UUID"
        VARCHAR(36)       user_id         FK  "→ users.id, NOT NULL"
        TEXT              pdb_id          "NOT NULL"
        TEXT              original_image_key "NOT NULL"
        TEXT              thumbnail_key
        TEXT              icon_key
        VARCHAR(500)      title
        VARCHAR(2000)     pdb_description
        VARCHAR(20)       source_type     "ENUM SourceType, NOT NULL"
        TEXT              pdb_file_key
        TEXT              status          "ENUM ProcessingStatus, NOT NULL"
        VARCHAR(2000)     style_metadata
        DATETIME          created_at      "NOT NULL"
        DATETIME          updated_at
    }

    datasets {
        VARCHAR(36)       id              PK "UUID"
        VARCHAR(255)      name            "NOT NULL"
        TEXT              data            "NOT NULL"
        VARCHAR(36)       project_id
        TEXT              project_metadata
        VARCHAR(36)       owner_user_id   FK "→ users.id, NOT NULL"
        DATETIME          created_at      "NOT NULL"
        DATETIME          updated_at      "NOT NULL"
    }

    analyses {
        VARCHAR(36)       id              PK "UUID"
        VARCHAR(255)      name            "NOT NULL"
        VARCHAR(100)      analysis_type   "NOT NULL"
        TEXT              source_cols
        TEXT              params
        TEXT              report
        TEXT              graph
        DATETIME          created_at      "NOT NULL"
        VARCHAR(36)       dataset_id      FK "→ datasets.id, NOT NULL"
    }

    users ||--o| password_credentials  : "has one (optional)"
    users ||--o{ user_identities       : "has many"
    users ||--o{ illustrations         : "owns many"
    users ||--o{ protein_recent        : "has many"
    users ||--o{ datasets              : "owns many"
    datasets ||--o{ analyses           : "has many"
```

### One-to-One Relationships

| Parent Table | Child Table | Join Column | Notes |
|---|---|---|---|
| `users` | `password_credentials` | `password_credentials.user_id` | Child PK = Parent PK (`@MapsId`); optional — only for `MANUAL` auth users |

### One-to-Many Relationships

| Parent Table | Child Table | FK Column in Child | Cascade | Notes |
|---|---|---|---|---|
| `users` | `user_identities` | `user_identities.user_id` | ALL, orphanRemoval | Unique on `(provider, provider_user_id)` |
| `users` | `illustrations` | `illustrations.owner_user_id` | ALL, orphanRemoval | Stores S3 key for illustration assets |
| `users` | `protein_recent` | `protein_recent.user_id` | — | Tracks protein visualization history |
| `users` | `datasets` | `datasets.owner_user_id` | — | Owns scientific dataset items |
| `datasets` | `analyses` | `analyses.dataset_id` | — | Owns regression and mathematical analyses |

### Enums

| Enum | Used In | Values |
|---|---|---|
| `AuthProvider` | `user_identities.provider` | `MANUAL`, `GOOGLE`, `MICROSOFT`, `ZOHO` |
| `ProcessingStatus` | `protein_recent.status` | `PENDING`, `PROCESSING`, `COMPLETED`, `FAILED` |
| `SourceType` | `protein_recent.source_type` | `PDB_SEARCH`, `FILE_UPLOAD` |
