# SciSketch Workspace Context

## Repositories

- `scisketch-client`: React 19 single-page app built with Webpack 5 and served with Nginx in Docker.
- `scisketch-server`: Spring Boot 3.5 / Java 21 backend with JPA, Spring Security, JWT cookies, PostgreSQL, Flyway, async processing, and S3-compatible object storage.
- `scisketch-utils`: Flask microservice that reads images from S3/MinIO, generates thumbnails/icons with Pillow, and writes them back.

## High-level architecture

1. The client talks only to the Spring backend, using `/api/...` routes.
2. The server stores uploaded protein snapshots in S3/MinIO and creates a `protein_recent` record in Postgres.
3. The server asynchronously calls the utils service `/process` endpoint.
4. The utils service reads the original image from S3/MinIO, creates `256x256` and `64x64` PNG derivatives, and uploads them back.
5. The client polls the server for recent protein records and loads thumbnails through the server download endpoint.

## scisketch-client

### Stack

- React 19
- Webpack dev server on port `5173`
- Tailwind/PostCSS
- Mol* for protein rendering
- Konva/canvas tooling for illustration editing
- Plotly/ECharts/PapaParse/XLSX for dataset and graph work

### Main entry points

- `src/main.jsx`: mounts the app inside `BrowserRouter`.
- `src/App.jsx`: defines routes:
  - `/` -> `IllustrationPage`
  - `/upload` -> `DatasetUploadPage`
  - `/analysis` -> `DatasetAndGraphIllustrationPage`
- `webpack.config.js`: alias `@ -> src`, output to `dist`, history API fallback enabled.

### Feature areas

- Illustration editor and canvas tooling under `src/components`, `src/components/canva`, `src/components/toolbar`, and `src/utils`.
- Dataset upload and graph creation under `src/components/dataset-graph`.
- Protein workflow under `src/components/pdb`.
- Large biological asset library under `src/components/Assets`.

### Protein flow in client

- `src/components/pdb/PdbPanel.jsx`
  - opens a Mol* viewer by PDB ID or uploaded local structure file
  - displays `RecentProteinList`
  - inserts completed thumbnails into the canvas via `/api/s3/download/...`
- `src/components/pdb/ProteinViewerModal.jsx`
  - renders the structure in Mol*
  - captures a transparent PNG snapshot
  - sends `multipart/form-data` POST to `/api/protein/v1/recent`
  - immediately inserts the captured data URL into the canvas
- `src/components/pdb/RecentProteinList.jsx`
  - fetches `/api/protein/v1/recent`
  - polls every 3 seconds while any item is `PENDING` or `PROCESSING`
  - renders thumbnail cards from `/api/s3/download/${item.thumbnailKey}`

### Current workspace state

- `node_modules` exists.
- `dist` exists.
- Working tree is dirty with protein-related changes:
  - modified: `src/components/pdb/PdbPanel.jsx`
  - modified: `src/components/pdb/ProteinViewerModal.jsx`
  - modified: `src/components/pdb/index.js`
  - untracked: `Dockerfile`
  - untracked: `nginx.conf`
  - untracked: `src/components/pdb/RecentProteinList.jsx`

## scisketch-server

### Stack

- Spring Boot `3.5.5`
- Java `21`
- Spring Web, JPA, Security, OAuth2 resource server
- PostgreSQL runtime driver
- Flyway
- AWS SDK v2 S3 client configured for MinIO-style path access

### Main runtime pieces

- `RenderApplication.java`
  - enables async execution
  - entity scan targets `com.scisketch.render.modal`
- `configuration/SecurityConfig.java`
  - stateless security
  - custom cookie-based JWT filter
  - public paths include `/protein/v1/**`, `/accounts/v1/create`, `/health`, etc.
- `filter/SecurityFilter.java`
  - extracts `jwt_token` from cookies
  - decodes JWT and stores `userId` as the auth principal
- `service/ImageProcessingService.java`
  - async POST to `${scisketch.utils.url:http://localhost:5001}/process`
  - updates `protein_recent` status and derivative keys
- `configuration/S3Config.java`
  - default endpoint `http://localhost:9000`
  - default credentials `minioadmin/minioadmin`

### HTTP API shape

- `controller/v1/ProteinController.java`
  - `POST /protein/v1/recent`
    - accepts `pdbId` and image file upload
    - uploads original image to bucket `protein-assets`
    - creates a DB record with `PROCESSING`
    - triggers async utils call
  - `GET /protein/v1/recent/{id}`
    - returns one processing record
  - `GET /protein/v1/recent`
    - returns user recents ordered by `createdAt`
- `controller/v1/AuthController.java`
  - `POST /auth/v1/login`
  - sets `jwt_token` cookie
- `controller/v1/AccountsController.java`
  - `POST /accounts/v1/create`
  - `GET /accounts/v1/details/{id}`
- `controller/S3Controller.java`
  - generic upload/download endpoints
  - currently hardcodes bucket `test-bucket`
  - this does not align with the protein flow bucket `protein-assets`

### Data model from Git history

These source files are deleted in the current working tree but exist in `HEAD`:

- entities:
  - `modal/Organizations.java`
  - `modal/Users.java`
  - `modal/Password.java`
  - `modal/ProteinRecent.java`
  - `modal/ProcessingStatus.java`
  - `modal/Roles.java`
  - `modal/UserRole.java`
  - `modal/UserWorkspaceMapping.java`
  - `modal/Workspaces.java`
- repositories:
  - `OrganizationsRepository`
  - `UsersRepository`
  - `PasswordRepository`
  - `ProteinRecentRepository`
- support:
  - `service/RepositoryService.java`
  - `persistence/UUID.java`
  - `persistence/UUIDGenerator.java`
  - `persistence/OrgContextHolder.java`
- Flyway migrations:
  - `V2__init_schema.sql`
  - `V3__transfer_roles.sql`
  - `V4__apply_rls.sql`
  - `V5__create_protein_recent_table.sql`

### Database notes

- `application.properties` sets:
  - `spring.profiles.active=dev`
  - `app.db-init-mode=cold`
- `JpaConfig.java` maps:
  - `cold -> hibernate.hbm2ddl.auto=create`
  - `warm -> update`
  - `validate -> validate`
- `application-dev.properties` currently has:
  - Postgres on `localhost:5432/postgres`
  - `spring.flyway.enabled=false`
  - `spring.jpa.hibernate.ddl-auto=cold`

The code appears to be in transition between Flyway-driven schema management and Hibernate auto-create/update. The custom `JpaConfig` is the active source of truth for `hibernate.hbm2ddl.auto`; the `spring.jpa.hibernate.ddl-auto=cold` value in properties is not a valid Hibernate mode.

### Current workspace state

- The repo is not buildable as checked out because the working tree has deleted core entity/repository/service files.
- `mvn -q -DskipTests compile` fails with missing symbols for:
  - `Users`
  - `Organizations`
  - `UsersRepository`
  - `RepositoryService.*`
  - related deleted persistence classes
- `git status --short` shows those files as deleted, not historically absent.

## scisketch-utils

### Stack

- Flask
- flask-cors
- boto3
- Pillow

### Main behavior

- `GET /health` returns `{"status":"healthy"}`
- `POST /process`
  - expects JSON with at least `key`
  - reads the original object from bucket `protein-assets` by default
  - writes:
    - `thumbnails/<filename>`
    - `icons/<filename>`
  - returns derivative keys and `status=success`

### Config defaults

- `S3_ENDPOINT=http://localhost:9000`
- `S3_ACCESS_KEY=minioadmin`
- `S3_SECRET_KEY=minioadmin`
- `S3_BUCKET=protein-assets`
- runs on port `5001`

### Current workspace state

- Minimal app only; README is still the default GitLab template and does not document actual behavior.
- `.venv` is absent.
- `python3 -m py_compile app.py` succeeds.
- Working tree is mostly untracked:
  - `.gitignore`
  - `.vscode/`
  - `Dockerfile`
  - `app.py`
  - `requirements.txt`

## Cross-repo integration assumptions

- The client expects the Spring app to be reverse-proxied behind `/api`.
- The server expects:
  - Postgres
  - an S3-compatible store such as MinIO
  - the utils service at `http://localhost:5001`
- The utils service assumes the same S3 endpoint/bucket as the server protein pipeline.

## Risks and inconsistencies

- The Spring server is currently incomplete in the working tree because core domain/repository files and migrations are deleted.
- `S3Controller` uses bucket `test-bucket`, while the protein pipeline uses `protein-assets`.
- Flyway migrations exist in Git history, but `application-dev.properties` disables Flyway.
- The client protein code is actively being modified in the working tree, so any follow-up changes should be made carefully around those existing edits.
- The utils repo lacks real documentation and environment setup guidance.

## Immediate follow-up options

1. Restore or reconcile the deleted server domain files if the current tree is meant to run.
2. Standardize storage and routing contracts across client, server, and utils.
3. Add a top-level local-dev setup document covering Postgres, MinIO, server, and utils startup order.
