# DevPulse

[![DevPulse CI](https://github.com/GhodasaraDevam/DevPulse/actions/workflows/ci.yml/badge.svg)](https://github.com/GhodasaraDevam/DevPulse/actions/workflows/ci.yml)

A full-stack, multi-tenant engineering project management, real-time collaboration, and project analytics platform built with **React 19 + TypeScript**, **Java 21 + Spring Boot 4.2**, and **Python 3.12+ FastAPI**, backed by **PostgreSQL 17**, **RabbitMQ 4**, and **MinIO**.

---

## Documentation Index

| Document | Description |
| --- | --- |
| [System Architecture](docs/ARCHITECTURE.md) | Three-service architecture, data ownership, transactional outbox, RabbitMQ, WebSocket invalidation, and ER diagram |
| [Requirements & RBAC](docs/REQUIREMENTS.md) | Functional & non-functional requirements and `ADMIN` / `MAINTAINER` / `MEMBER` permissions matrix |
| [User Guide](docs/USER_GUIDE.md) | Step-by-step walkthrough of every implemented route and feature |
| [Complete Demo Guide](docs/DEMO_GUIDE.md) | 5-minute and 10–15-minute live presentation scripts (*From Login to Project Analytics*) |
| [Interview & Presentation Guide](docs/INTERVIEW_GUIDE.md) | Elevator pitches, engineering challenges, Q&A guidance, and honest trade-offs |
| [GitHub Integration & Roadmap](docs/GITHUB_INTEGRATION.md) | Current GitHub repository/webhook capabilities, retry observability, known limitations, and planned GitHub App roadmap |
| [CI/CD & Release Verification](docs/CICD.md) | GitHub Actions parallel jobs, isolated test services, Flyway/Alembic migration checks, container builds, and security scanning |
| [Deployment & Recovery Runbook](docs/DEPLOYMENT.md) | Secret generation, production health verification, PostgreSQL/MinIO backup & restore, and failure recovery |

---

## 1. Project Overview

DevPulse helps engineering teams organize multi-tenant **workspaces**, **projects**, **issues**, **sprints**, **comments**, **file attachments**, **notifications**, and **project analytics** in one unified application, with real-time UI synchronization over WebSockets and project-level GitHub webhook integration.

### Problem Statement
Software teams frequently coordinate work across disconnected tools—an issue tracker, a sprint planner, a file store, a notification system, and separate analytics dashboards. This fragmentation creates manual overhead, stale metrics, and inconsistent access control. DevPulse addresses this by unifying core project workflows behind a single transactional backend with an event-driven analytics and real-time notification pipeline.

### Why DevPulse?
- **Unified Workflow:** Workspaces, projects, issues, comments, attachments, sprints, and analytics share consistent workspace role-based access control (`ADMIN`, `MAINTAINER`, `MEMBER`).
- **Event-Driven Reliability:** A PostgreSQL transactional outbox guarantees domain events reach RabbitMQ without dual-write drift.
- **Real-Time Collaboration:** STOMP over WebSocket notifies connected workspace members so views stay fresh via targeted React Query invalidation.
- **Decoupled Analytics:** A dedicated Python FastAPI service consumes domain events into an isolated `analytics` schema to compute delivery metrics without overloading OLTP tables.

### Project Objectives
- Enforce strict tenant isolation and role-based authorization on every backend endpoint.
- Deliver durable, idempotent background processing for outbox events, notifications, MinIO cleanup, and GitHub webhooks.
- Provide actionable project metrics (Velocity, Burndown, Throughput, Cycle Time, Team Workload, Bottlenecks) via an eventually consistent read model.
- Maintain responsive, accessible UI flows across Desktop (`1440×900`), Tablet (`768×1024`), and Mobile (`375×812`).

### Target Users
- **Developers:** Track assigned issues, update statuses, comment, attach artifacts, and link commits/PRs via issue keys.
- **Project Maintainers & Team Leads:** Manage projects, sprints, labels, GitHub repository links, and monitor bottlenecks/velocity.
- **Workspace Administrators:** Manage workspace membership, roles, and lifecycle settings.

---

## 2. Key Features

### Implemented
- **Authentication & Session Security:** Registration, login, BCrypt password hashing, in-memory JWT access tokens, rotating HTTP-only refresh cookies, and single-flight 401 token refresh.
- **Workspaces & RBAC:** Multi-workspace membership with `ADMIN`, `MAINTAINER`, and `MEMBER` roles plus final-admin protection (`409 Conflict`).
- **Projects & Issues:** Project creation/status/deletion, unique project keys (`CORE-1`), issue search/filtering, priority/status transitions, labels, comments, and chronological activity history.
- **MinIO Attachments:** Upload, download, and asynchronous object cleanup (`storage_cleanup_tasks`) on deletion.
- **Sprints:** Create, edit, start, and complete sprints; assign/remove issues (unfinished issues return to backlog on completion).
- **Real-Time Sync & Notifications:** STOMP `/ws` topic fanout (`/topic/workspaces/{workspaceId}/events` and `/user/queue/notifications`), event deduplication, and persistent user notifications.
- **Project Analytics:** Sprint Velocity, Sprint Burndown, Throughput, Cycle Time, Team Workload, and Bottlenecks via `devpulse-analytics`.
- **GitHub Integration (Manual Metadata, GitHub App Onboarding, Lifecycle Webhooks & Observability):** Connect/view/disconnect project repositories via GitHub App installation (`GITHUB_APP_ENABLED=true`) or manual metadata (`ADMIN`/`MAINTAINER` write, `MEMBER` read-only), process `push`, `pull_request`, `installation` (`created`, `suspend`, `unsuspend`, `deleted`), and `installation_repositories` (`added`, `removed`) webhooks via global HMAC-SHA256 verification and `FOR UPDATE SKIP LOCKED` worker, list linked commits/PRs per issue (`GET .../github-references`), inspect project webhook delivery health (`GET .../webhook-health`), and queue auditable manual retries for `FAILED` deliveries (`POST .../deliveries/{deliveryId}/retry`).

### Partial / Planned
- **Kanban Board:** Backend endpoints exist (`KanbanBoardController`), while the frontend currently exposes Issues and Sprints views rather than a dedicated board route.
- **GitHub API Backfill Sync:** Linked commits and pull requests are populated from inbound webhooks after connection; historical commit/PR backfill via the GitHub API is planned (see [GitHub Integration & Roadmap](docs/GITHUB_INTEGRATION.md)).

---

## 3. Technology Stack

| Layer | Technologies (Verified) | Purpose |
| --- | --- | --- |
| **Frontend** | React `19.3.1`, TypeScript `~6.0.3`, Vite `8.4.0`, Tailwind CSS `4.3.5`, React Router `7.18.7`, TanStack React Query `5.108.6`, Axios `1.22.0`, `@stomp/stompjs` `7.5.0`, Recharts `3.11.3`, Lucide React `1.88.0` | SPA UI, typed REST clients, single-flight token refresh, STOMP real-time cache invalidation, and analytics charts |
| **Backend** | Java `21`, Spring Boot `4.2.0`, Spring Data JPA, Spring Security (OAuth2 Resource Server JWT), Flyway, Spring AMQP (RabbitMQ), Spring WebSocket/STOMP, AWS SDK S3 `2.31.12` | Transactional REST API, RBAC, Flyway migrations (`V1`–`V20`), outbox relay, WebSocket fanout, MinIO S3 client, and GitHub webhook worker |
| **Analytics** | Python `>=3.12`, FastAPI `>=0.115`, SQLAlchemy Async `>=2.0.36`, asyncpg `>=0.30`, Alembic `>=1.14`, aio-pika `>=9.5`, PyJWT `>=2.10`, Uvicorn | RabbitMQ domain event consumer, `analytics` schema migrations, and 6 project analytics REST endpoints |
| **Infrastructure** | PostgreSQL `17`, RabbitMQ `4-management`, MinIO, Docker Compose | Relational storage (`public` + `analytics` schemas), domain event bus, S3-compatible attachment storage |

---

## 4. System Architecture

```mermaid
flowchart LR
    Browser["React SPA (:5173)"]
    Backend["Spring Boot API & WS (:8080)"]
    Analytics["FastAPI Analytics (:8000)"]
    PG[("PostgreSQL 17 (:5433)")]
    RMQ["RabbitMQ 4 (:5672)"]
    MinIO["MinIO (:9000)"]

    Browser -- "/api/*" --> Backend
    Browser -- "/analytics/*" --> Analytics
    Browser <-- "STOMP /ws" --> Backend

    Backend -- "JPA / Flyway (public)" --> PG
    Backend -- "S3 SDK" --> MinIO
    Backend -- "Transactional Outbox" --> RMQ

    RMQ -- "notifications & websocket queues" --> Backend
    RMQ -- "devpulse.analytics.queue" --> Analytics
    Analytics -- "SQLAlchemy / Alembic (analytics)" --> PG
```

See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) for the full data-flow and entity-relationship diagrams.

---

## 5. Repository Structure

```text
DevPulse/
├── docker-compose.yml              # PostgreSQL 17, RabbitMQ 4, MinIO
├── docs/                           # Architecture, requirements, user, demo, interview & GitHub docs
├── devpulse-backend/               # Java 21 / Spring Boot 4.2 Maven project
│   ├── mvnw / pom.xml
│   └── src/main/
│       ├── java/com/devpulse/backend/
│       │   ├── auth/               # JWT auth, refresh tokens, SecurityConfig
│       │   ├── workspace/          # Workspaces, members, RBAC
│       │   ├── project/            # Projects & status lifecycle
│       │   ├── issue/              # Issues, labels, comments, activities, attachments
│       │   ├── sprint/             # Sprints & sprint-issue assignments
│       │   ├── kanban/             # Backend board endpoints
│       │   ├── github/             # Repo links, HMAC webhook receiver, durable worker
│       │   ├── outbox/             # Transactional outbox & RabbitMQ relay
│       │   ├── notification/       # RabbitMQ notification consumer & REST API
│       │   └── websocket/          # STOMP broker & domain event bridge
│       └── resources/
│           ├── application.properties
│           ├── application-dev.properties
│           └── db/migration/       # Flyway V1..V20
├── devpulse-analytics/             # Python FastAPI analytics service
│   ├── main.py / pyproject.toml / .env.example
│   ├── alembic/                    # Alembic migrations for `analytics` schema
│   ├── api/                        # Health & /api/v1/analytics/* endpoints
│   ├── analytics/                  # Velocity, burndown, throughput, cycle time, workload, bottlenecks
│   ├── consumers/                  # aio-pika RabbitMQ consumer
│   └── tests/                      # pytest suite
└── devpulse-frontend/              # React 19 + TypeScript + Vite SPA
    ├── package.json / vite.config.ts / .env.example
    ├── src/
    │   ├── api/                    # apiClient, analyticsClient, WebSocketManager
    │   ├── app/                    # App, providers, router
    │   ├── components/             # Shared UI & layout components
    │   └── features/               # auth, workspace, projects, issues, sprints, notifications, analytics, github, realtime
```

---

## 6. Prerequisites

Verify required tools before starting:

```bash
git --version
docker --version && docker compose version
java -version          # Java 21 required
python3 --version      # Python 3.12+ required
node -v && npm -v      # Node.js 22+ recommended
```

Required local ports: `5173` (frontend), `8080` (backend), `8000` (analytics), `5433` (PostgreSQL), `5672` / `15672` (RabbitMQ), `9000` / `9001` (MinIO).

---

## 7. Environment Configuration

> **Security Note:** `.env.example` files contain safe local placeholders only—never commit real secrets or overwrite an existing `.env` file.

- **`devpulse-backend`:** When started with `-Dspring-boot.run.profiles=dev`, `application-dev.properties` supplies local development defaults (`JWT_SECRET`, `MINIO_*`, `RABBITMQ_*`, `WS_ALLOWED_ORIGINS=http://localhost:5173`, `GITHUB_WEBHOOK_SECRET`). Outside the `dev` profile, `JWT_SECRET` (min 32 bytes), `GITHUB_WEBHOOK_SECRET`, RabbitMQ, and MinIO credentials must be provided via environment variables.
  - **GitHub App & Webhook Configuration:** `GITHUB_APP_ENABLED` (default `false`), `GITHUB_APP_ID`, `GITHUB_APP_SLUG`, `GITHUB_APP_PRIVATE_KEY_PEM`, `GITHUB_APP_API_BASE_URL`, `GITHUB_APP_API_VERSION`, `GITHUB_APP_CONNECT_TIMEOUT_MS`, `GITHUB_APP_READ_TIMEOUT_MS`, `GITHUB_APP_TOKEN_REFRESH_BUFFER_SECONDS`, `GITHUB_MANUAL_CONNECTION_ENABLED` (default `true`), and `GITHUB_WEBHOOK_SECRET`. See [docs/GITHUB_INTEGRATION.md](docs/GITHUB_INTEGRATION.md) for defaults and validation rules.
- **`devpulse-analytics`:** Copy `devpulse-analytics/.env.example` to `devpulse-analytics/.env` and set `JWT_SECRET` to match `devpulse-backend` (for the `dev` profile default, use `devpulse-local-dev-jwt-secret-key-change-in-production-min-32-bytes`).
- **`devpulse-frontend`:** `devpulse-frontend/.env.example` defines `VITE_API_BASE_URL`, `VITE_ANALYTICS_BASE_URL=/analytics`, and `VITE_WS_URL`. In development, Vite proxies `/api`, `/analytics`, and `/ws` automatically.

---

## 8. Complete Local Installation & Startup Guide

**Recommended startup order:** Infrastructure (`docker compose`) → Backend (`:8080`) → Analytics (`:8000`) → Frontend (`:5173`).

### Step 1 — Clone the repository

```bash
git clone https://github.com/GhodasaraDevam/DevPulse.git
cd DevPulse
```

### Step 2 — Start infrastructure (PostgreSQL, RabbitMQ, MinIO)

```bash
docker compose up -d
docker compose ps
```

### Step 3 — Configure analytics environment

```bash
cd devpulse-analytics
cp .env.example .env
# Edit .env so JWT_SECRET matches devpulse-backend (min 32 bytes)
cd ..
```

### Step 4 — Start `devpulse-backend` (Port `8080`)

```bash
cd devpulse-backend
./mvnw spring-boot:run -Dspring-boot.run.profiles=dev
```

Verify health in another terminal:

```bash
curl http://localhost:8080/actuator/health
```

### Step 5 — Start `devpulse-analytics` (Port `8000`)

```bash
cd devpulse-analytics
python3 -m venv .venv
.venv/bin/pip install -e ".[dev]"
.venv/bin/alembic upgrade head
.venv/bin/uvicorn main:app --host 0.0.0.0 --port 8000 --reload
```

Verify health:

```bash
curl http://localhost:8000/health
```

### Step 6 — Start `devpulse-frontend` (Port `5173`)

```bash
cd devpulse-frontend
npm install
npm run dev
```

Open `http://localhost:5173` in your browser.

### Step 7 — Verification Checklist
- `http://localhost:5173` renders the login/workspaces UI.
- `http://localhost:8080/actuator/health` returns `"status":"UP"` for `db`, `rabbit`, and `minio`.
- `http://localhost:8000/health` returns healthy status.
- RabbitMQ UI is reachable at `http://localhost:15672` and MinIO Console at `http://localhost:9001`.

### Step 8 — Safe Shutdown (Preserves Data)

Stop `devpulse-frontend`, `devpulse-analytics`, and `devpulse-backend` with `Ctrl+C`, then stop Docker containers without removing volumes:

```bash
docker compose down
```

---

## 9. Production Deployment (Docker Compose & Nginx)

A production-oriented stack is defined in `docker-compose.prod.yml` with multi-stage Dockerfiles for `devpulse-backend`, `devpulse-frontend` (Nginx), and `devpulse-analytics`.

### Prerequisites & Topology Rules
- **Single Public Entry Point:** Only `frontend` (Nginx) publishes a host port (`DEVPULSE_PUBLIC_PORT`, default `80`). PostgreSQL, RabbitMQ (+ management UI), MinIO (+ console), Backend (+ Actuator), and Analytics remain on the internal Docker bridge network (`devpulse_internal`).
- **Reverse-Proxy Routing:** Nginx serves the compiled React SPA on `/` and proxies `/api/` → `backend:8080`, `/ws` → `backend:8080` (WebSocket/STOMP upgrade), and `/analytics/` → `analytics:8000/` (stripping the `/analytics/` prefix). `/actuator` is blocked publicly (`404`).
- **HTTPS/TLS & Cookies:** Terminate TLS at a trusted reverse proxy/load balancer in front of Nginx. `AUTH_COOKIE_SECURE` defaults to `true` in production (`application.properties`), and `CORS_ALLOWED_ORIGINS` / `WS_ALLOWED_ORIGINS` must match your public `https://` origin.
- **Shared Database Requirement:** `devpulse-backend` (`public` schema, Flyway `V1`–`V20`) and `devpulse-analytics` (`analytics` schema, Alembic) **must** connect to the same PostgreSQL database so Phase 16.22 advisory-lock coordination between outbox retention and analytics rebuilds works safely.
- **Deployment Ordering & One-Shot Analytics Migration:** `backend` starts with `SPRING_PROFILES_ACTIVE=prod` after `postgres`, `rabbitmq`, and `minio` are healthy and runs Flyway migrations before exposing `/actuator/health/readiness`. `analytics-migrate` runs `validate_migration_config()` and `alembic upgrade head` once before `analytics` starts (preventing multi-replica migration races). `frontend` starts once both `backend` and `analytics` are healthy.
- **Rate Limiting, Correlation & Metrics:** Public `/api/v1/auth/**` and `/api/v1/webhooks/github` endpoints are protected by PostgreSQL-backed rate limiting (`RATE_LIMIT_*`, returning HTTP `429` + `Retry-After`). `X-Request-Id` is validated/generated and propagated across HTTP and RabbitMQ logs. Backend `/actuator/prometheus` and analytics `/metrics` are exposed only inside `devpulse_internal` (blocked publicly by Nginx with `404`).

### Production Startup

1. Copy `.env.prod.example` to `.env.prod` and replace every placeholder with strong production credentials (`JWT_SECRET` ≥ 32 bytes, `POSTGRES_PASSWORD`, `RABBITMQ_PASS`, `MINIO_ROOT_PASSWORD`, `GITHUB_WEBHOOK_SECRET`, `ANALYTICS_ADMIN_API_KEY`, `CORS_ALLOWED_ORIGINS`, `WS_ALLOWED_ORIGINS`).
2. Build and start the stack:
   ```bash
   docker compose --env-file .env.prod -f docker-compose.prod.yml up -d --build
   docker compose --env-file .env.prod -f docker-compose.prod.yml ps
   ```
3. Internal health-check locations (accessible inside the Docker network, not exposed publicly):
   - Backend liveness/readiness: `http://backend:8080/actuator/health/liveness` and `/actuator/health/readiness`
   - Analytics liveness/readiness: `http://analytics:8000/health/live` and `/health/ready`
   - Nginx container health: `http://127.0.0.1:8080/healthz`
4. Safe shutdown & restart (preserves stateful volumes):
   ```bash
   docker compose --env-file .env.prod -f docker-compose.prod.yml down
   # Or restart a single service after config update:
   docker compose --env-file .env.prod -f docker-compose.prod.yml up -d --no-deps backend
   ```

---

## 10. Testing & Quality Checks

### Automated CI Pipeline ([`.github/workflows/ci.yml`](.github/workflows/ci.yml))
Six independent parallel jobs run on pull requests to `main`, pushes to `main`, and `workflow_dispatch` (see [docs/CICD.md](docs/CICD.md) for full details):
- **`backend-test`**: Java 21 + `./mvnw test -B` against isolated `postgres:17`, `rabbitmq:4-management`, and ephemeral MinIO.
- **`frontend-test`**: Node 22 + `npm ci`, `npm test`, `npm run lint`, and `npm run build`.
- **`analytics-test`**: Python 3.12 + `alembic upgrade head` and `pytest -v` against two isolated `postgres:17` instances and `rabbitmq:4-management`.
- **`migration-verification`**: Clean-database Flyway (`public` schema) and Alembic (`analytics` schema) migration + schema ownership verification.
- **`container-build`**: `docker-compose.prod.yml` validation with `.env.prod.example` and BuildKit image builds for all 3 services (`push: false`).
- **`security-and-consistency`**: `actionlint`, Gitleaks (`--redact`), `npm audit --audit-level=high`, `pip-audit`, and Trivy (`HIGH,CRITICAL`).

> **Deployment Limitation:** CI verifies builds, tests, migrations, and security checks only. Automated image registry pushes and live server deployment are not yet automated.

### Local Verification Commands

- **Frontend tests, lint, and build** (`devpulse-frontend/`):
  ```bash
  npm ci
  npm test        # runs vitest run
  npm run lint    # runs eslint .
  npm run build   # runs tsc -b && vite build
  ```
- **Analytics tests** (`devpulse-analytics/`):
  ```bash
  .venv/bin/pytest -v
  ```
- **Backend tests** (`devpulse-backend/`):
  Run backend integration tests against an isolated PostgreSQL 17 instance (port `5434`) and an isolated RabbitMQ 4 instance (port `5673`), rather than the shared development services (`5433` / `5672`):
  ```bash
  SPRING_DATASOURCE_URL=jdbc:postgresql://localhost:5434/devpulse_test \
  SPRING_DATASOURCE_USERNAME=devpulse_test \
  SPRING_DATASOURCE_PASSWORD=<test-db-password> \
  SPRING_RABBITMQ_HOST=localhost \
  SPRING_RABBITMQ_PORT=5673 \
  SPRING_RABBITMQ_USERNAME=guest \
  SPRING_RABBITMQ_PASSWORD=guest \
  ./mvnw test
  ```
  > **Caution:** `GitHubIntegrationTest` and other `@SpringBootTest` suites with `@ActiveProfiles("dev")` default to `localhost:5433/devpulse` and `localhost:5672` if those environment variables are omitted. Always target dedicated, disposable test containers rather than a shared persistent local database with QA data.

### Interpreting Failed CI Jobs & Migration Verification
- **`backend-test` / `analytics-test` failures:** Download the `backend-surefire-reports` or `analytics-junit-report` artifact from the workflow run to inspect exact failing test cases and stack traces.
- **`migration-verification` failures:** Indicates a broken Flyway (`public`) or Alembic (`analytics`) migration script, checksum mismatch, or schema ownership conflict on a clean PostgreSQL 17 database.
- **`container-build` failures:** Indicates a broken Dockerfile, invalid `docker-compose.prod.yml` interpolation against `.env.prod.example`, or Alembic accidentally added back into `devpulse-analytics/Dockerfile` startup.
- **`security-and-consistency` failures:** Indicates a leaked secret pattern (Gitleaks), invalid workflow YAML (`actionlint`), or `HIGH`/`CRITICAL` dependency vulnerability (`npm audit`, `pip-audit`, Trivy).

---

## 10. Troubleshooting

| Symptom | Cause & Verified Remedy |
| --- | --- |
| **Frontend proxy returns `502 Bad Gateway`** | `devpulse-backend` (`:8080`) or `devpulse-analytics` (`:8000`) is not running or blocked by a proxy. Start the service and verify `/actuator/health` or `/health`. |
| **Backend fails at startup: `JWT_SECRET` or `GITHUB_WEBHOOK_SECRET` missing** | Running without `-Dspring-boot.run.profiles=dev` or missing env vars. Pass `-Dspring-boot.run.profiles=dev` for local dev. |
| **Analytics returns `401 Unauthorized`** | `JWT_SECRET` in `devpulse-analytics/.env` does not match `devpulse-backend`'s `app.auth.jwt.secret`. Align both secrets and restart Uvicorn. |
| **PostgreSQL connection refused on `5433`** | Docker infrastructure is not running. Run `docker compose up -d` and wait for `postgres` healthcheck. |
| **Java version error during `./mvnw`** | Ensure `java -version` reports Java 21. |
| **WebSocket `/ws` fails to connect** | Verify `WS_ALLOWED_ORIGINS` includes `http://localhost:5173` (default in `dev` profile) and backend is running on `:8080`. |

---

## 11. Screenshots (Optional)

See [docs/DEPLOYMENT.md](docs/DEPLOYMENT.md) for secret generation, post-deployment health checks, PostgreSQL/MinIO backup & restore, and rollback procedures.
