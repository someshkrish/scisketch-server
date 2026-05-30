# SciSketch Docker Guide

This guide provides an overview of the SciSketch microservices architecture, how to manage the development environment using Docker Compose, and considerations for moving to production.

## Architecture Overview

SciSketch is composed of several microservices coordinated via Docker Compose:

| Service | Technology | Port (Host) | Description |
| :--- | :--- | :--- | :--- |
| `scisketch-client` | React / Webpack | 3000 | Frontend UI with Hot Module Replacement (HMR). |
| `scisketch-server` | Java / Spring Boot | 8080 | Core API, handles data persistence and business logic. |
| `scisketch-utils` | Python / Flask | 5001 | Image processing utility (cropping, thumbnail generation). |
| `db` | PostgreSQL 15 | 5433 | Primary relational database. |
| `minio` | MinIO | 9000/9001 | S3-compatible object storage for protein assets. |

---

## Development Workflow

The environment is optimized for development with **Hot Reload** enabled for all services.

### How it works:
- **Volume Mounts**: Local source directories are mounted into the containers.
- **Auto-Reload**:
    - **Client**: Webpack Dev Server watches for changes and pushes updates to the browser.
    - **Server**: Spring Boot DevTools watches for class changes and restarts the context.
    - **Utils**: Flask runs in Debug mode and reloads when Python files are saved.

---

## Common Commands

Run these commands from the project root directory.

### Starting and Stopping
- **Start everything** (background):
  ```bash
  docker-compose up -d
  ```
- **Stop and remove containers**:
  ```bash
  docker-compose down
  ```
- **Stop and remove containers + volumes** (WARNING: wipes DB and S3 data):
  ```bash
  docker-compose down -v
  ```

### Rebuilding
- **Rebuild and restart a specific service**:
  ```bash
  docker-compose up -d --build scisketch-server
  ```
- **Force a fresh build of everything**:
  ```bash
  docker-compose up -d --build
  ```

### Monitoring
- **View logs for all services**:
  ```bash
  docker-compose logs -f
  ```
- **View logs for a specific service**:
  ```bash
  docker-compose logs -f scisketch-client
  ```

### Utilities
- **Check container status**:
  ```bash
  docker-compose ps
  ```
- **Open a shell inside a container**:
  ```bash
  docker-compose exec scisketch-server sh
  ```

---

## Moving to Production

The current `docker-compose.yml` is **not suitable for production**. When deploying, consider the following changes:

### 1. Security
- **Change Default Credentials**: Update all passwords and access keys (Postgres, MinIO).
- **Environment Variables**: Use a dedicated secrets manager or a `.env` file that is NOT checked into version control.
- **SSL/TLS**: Implement a reverse proxy (like Nginx or Traefik) with Certbot to handle HTTPS.

### 2. Networking
- **Close Public Ports**: Don't expose `db` (5433) or `utils` (5001) to the public internet. Only the Frontend (and potentially the Server API) should be accessible.
- **Internal Communication**: Services should communicate via the internal Docker network name (e.g., `http://scisketch-server:8080`).

### 3. Build & Runtime
- **Multi-stage Builds**: Use the `Dockerfile`'s build stages in production to create slim, optimized images (e.g., serving the React build via Nginx).
- **Remove DevTools**: Remove `spring-boot-devtools` from the production JAR.
- **No Source Mounting**: Remove volume mounts for source code. Include the code/artifacts inside the image.

### 4. Infrastructure
- **Managed Services**: Consider using managed PostgreSQL (AWS RDS, Google Cloud SQL) instead of a containerized DB.
- **Object Storage**: Use Amazon S3 or Google Cloud Storage instead of local MinIO.
- **Orchestration**: Transition to Kubernetes or AWS ECS for better scaling and high availability.
