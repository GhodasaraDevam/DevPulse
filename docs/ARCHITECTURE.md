# DevPulse System Architecture

DevPulse uses a three-application architecture backed by PostgreSQL, RabbitMQ, and MinIO.

## 1. Service Responsibilities & Data Ownership

| Service | Ownership | Key Responsibilities |
| --- | --- | --- |
| **`devpulse-backend`** (Java 21 / Spring Boot 4.2) | `public` schema in PostgreSQL | Source of truth for auth, workspaces, memberships, projects, issues, labels, sprints, comments, activity history, attachments, notifications, GitHub App installations/repositories/webhooks, transactional outbox, and STOMP WebSocket fanout |
| **`devpulse-analytics`** (Python 3.12+ / FastAPI) | `analytics` schema in PostgreSQL | Consumes domain events from RabbitMQ (`devpulse.analytics.queue`) into idempotent projections and serves 6 read-only project analytics endpoints |
| **`devpulse-frontend`** (React 19 / TypeScript / Vite) | Browser UI & TanStack Query cache | Renders workspace-scoped views, manages access-token refresh, subscribes to `/topic/workspaces/{workspaceId}/events` and `/user/queue/notifications` via STOMP, and routes events to targeted query invalidations |

## 2. Communication Paths

```mermaid
flowchart LR
    Browser["React SPA (devpulse-frontend :5173)"]
    Backend["Spring Boot API & WS (devpulse-backend :8080)"]
    Analytics["FastAPI Analytics (devpulse-analytics :8000)"]
    PG_App[("PostgreSQL :5433 (public schema)")]
    PG_Ana[("PostgreSQL :5433 (analytics schema)")]
    RMQ["RabbitMQ :5672 (devpulse.domain.events)"]
    MinIO["MinIO :9000 (devpulse-attachments)"]

    Browser -- "REST /api/*" --> Backend
    Browser -- "REST /analytics/*" --> Analytics
    Browser <-- "STOMP /ws" --> Backend

    Backend -- "JPA + Flyway" --> PG_App
    Backend -- "S3 SDK (attachments)" --> MinIO
    Backend -- "Outbox Publisher" --> RMQ

    RMQ -- "devpulse.notifications.queue" --> Backend
    RMQ -- "devpulse.domain.events.queue" --> Backend
    RMQ -- "devpulse.analytics.queue" --> Analytics
    Analytics -- "SQLAlchemy + Alembic" --> PG_Ana
```

### Why This Architecture?
- **Java Backend as Source of Truth:** All transactional mutations, RBAC checks (`WorkspaceAuthorizationService`), and domain invariants live in `devpulse-backend`.
- **Transactional Outbox (`outbox_events`):** Domain events are written in the same PostgreSQL transaction as business entities, then published to RabbitMQ (`devpulse.events` topic exchange, with `devpulse.dlx` dead-letter exchange) by a scheduled outbox relay with exponential backoff and lock recovery. This prevents dual-write drift between database state and message delivery.
- **Separate `analytics` Schema:** `devpulse-analytics` maintains its own projection tables via Alembic (`alembic/versions/0001`–`0003`), decoupled from Hibernate/Flyway tables, and achieves eventual consistency via RabbitMQ event consumption with deterministic per-aggregate sequence ordering and shared-DB advisory-lock coordination (`Phase 16.22`).
- **Targeted WebSocket Invalidation:** Instead of pushing mutable state directly into frontend caches, `DomainEventWebSocketBridge` consumes `devpulse.domain.events.queue`, broadcasts validated event envelopes over `/topic/workspaces/{workspaceId}/events` (and user notifications over `/user/queue/notifications`), and `workspace-event-router.ts` invalidates only affected React Query keys (including project GitHub repository, webhook delivery health, and issue GitHub reference queries) so REST remains authoritative.
- **GitHub App & Webhook Architecture:** Workspace admins/maintainers can authorize a GitHub App installation via single-use SHA-256 `github_app_install_states` tokens, verified against GitHub using RS256 App JWTs (`GitHubAppJwtSigner`). Installation access tokens are cached in-memory by `GitHubInstallationTokenManager` with a configurable refresh safety buffer and never persisted to PostgreSQL. One non-`DELETED` installation per workspace is enforced at the database level (`V17`). Incoming webhooks (`POST /api/v1/webhooks/github`) are verified via HMAC-SHA256, deduplicated in `github_webhook_deliveries`, claimed with `FOR UPDATE SKIP LOCKED` + `claim_token` fencing, and audited in `github_webhook_retry_history`. Installation lifecycle (`installation.*`) and repository-access (`installation_repositories.*`) events synchronize installation status (`ACTIVE`, `SUSPENDED`, `DELETED`) and mark revoked `GITHUB_APP` repository connections inactive without deleting issue references or modifying `MANUAL` connections.
- **Cross-Service Authentication:** Both `devpulse-backend` and `devpulse-analytics` validate JWT Bearer tokens using the shared `JWT_SECRET` (`HS256`, issuer `devpulse-backend`), and `devpulse-analytics` verifies workspace membership against `BACKEND_AUTH_VERIFY_URL` (`GET /api/v1/workspaces`).

## 3. Core Database Entity Relationships

```mermaid
erDiagram
    USERS ||--o{ REFRESH_TOKENS : "holds"
    USERS ||--o{ WORKSPACE_MEMBERS : "belongs to"
    WORKSPACES ||--o{ WORKSPACE_MEMBERS : "has"
    WORKSPACES ||--o{ PROJECTS : "contains"
    WORKSPACES ||--o{ ISSUE_LABELS : "defines"
    WORKSPACES ||--o{ GITHUB_INSTALLATIONS : "authorizes"
    PROJECTS ||--o{ GITHUB_APP_INSTALL_STATES : "initiates"
    USERS ||--o{ GITHUB_APP_INSTALL_STATES : "requests"
    USERS ||--o{ GITHUB_INSTALLATIONS : "installs"
    GITHUB_INSTALLATIONS ||--o{ GITHUB_REPOSITORIES : "authorizes"
    PROJECTS ||--o{ ISSUES : "tracks"
    PROJECTS ||--o{ SPRINTS : "plans"
    PROJECTS ||--o| GITHUB_REPOSITORIES : "links"
    SPRINTS ||--o{ SPRINT_ISSUES : "includes"
    ISSUES ||--o{ SPRINT_ISSUES : "assigned via"
    ISSUES ||--o{ ISSUE_LABEL_ASSIGNMENTS : "tagged with"
    ISSUE_LABELS ||--o{ ISSUE_LABEL_ASSIGNMENTS : "applied via"
    ISSUES ||--o{ ISSUE_COMMENTS : "has"
    ISSUES ||--o{ ISSUE_ACTIVITIES : "logs"
    ISSUES ||--o{ ISSUE_ATTACHMENTS : "stores"
    ISSUES ||--o{ GITHUB_ISSUE_REFERENCES : "references"
    GITHUB_WEBHOOK_DELIVERIES ||--o{ GITHUB_WEBHOOK_RETRY_HISTORY : "audits"
    USERS ||--o{ GITHUB_WEBHOOK_RETRY_HISTORY : "triggers"
    USERS ||--o{ NOTIFICATIONS : "receives"
```

- **Flyway (`devpulse-backend`)** owns the `public` schema and manages `V1` through `V20` migrations in `devpulse-backend/src/main/resources/db/migration/`.
- **Alembic (`devpulse-analytics`)** owns the `analytics` schema and manages analytics projection migrations in `devpulse-analytics/alembic/versions/`.
- **Transactional Outbox & MinIO Cleanup:** `outbox_events` (`V8`) and `storage_cleanup_tasks` (`V13`) are decoupled background queues without database foreign-key constraints. Outbox events capture domain mutations for RabbitMQ relay, and deleting an attachment or project records a task in `storage_cleanup_tasks` for asynchronous MinIO object removal.
