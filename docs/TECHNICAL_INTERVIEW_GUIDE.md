# DevPulse — Technical Interview Preparation Guide

A comprehensive, implementation-grounded reference for explaining DevPulse in software engineering interviews. Every symbol, schema, queue, migration, and trade-off below is verified against the actual repository source.

---

## 1. Project Architecture

### Why Three Services?
DevPulse separates responsibilities across three applications rather than forcing everything into one runtime or splitting prematurely into dozens of microservices:
1. **`devpulse-backend` (Java 21 / Spring Boot 4.2, `:8080`):** Modular monolith acting as the transactional source of truth (`public` schema). Handles authentication, multi-tenant RBAC, projects, issues, sprints, comments, activity history, MinIO attachments, GitHub integration, transactional outbox relay, notification persistence, and STOMP WebSockets.
2. **`devpulse-analytics` (Python 3.12+ / FastAPI, `:8000`):** Dedicated polyglot read-model service (`analytics` schema). Consumes domain events asynchronously from RabbitMQ (`devpulse.analytics.queue`) and serves 6 analytical endpoints (`velocity`, `burndown`, `throughput`, `cycle-time`, `workload`, `bottlenecks`) without contending with OLTP transactions.
3. **`devpulse-frontend` (React 19 / TypeScript / Vite, `:5173`):** Single-page application using TanStack React Query for server state, Axios with single-flight `401` token refresh, and `@stomp/stompjs` for targeted real-time cache invalidation.

### System Architecture & Data Flow

```mermaid
flowchart LR
    Browser["React 19 SPA (:5173)"]
    Nginx["Nginx Reverse Proxy (prod :80 -> :8080)"]
    Backend["Spring Boot Modular Monolith (:8080)"]
    Analytics["FastAPI Analytics Service (:8000)"]
    PG_Pub[("PostgreSQL 17 (public schema, Flyway V1-V20)")]
    PG_Ana[("PostgreSQL 17 (analytics schema, Alembic 0001-0003)")]
    RMQ["RabbitMQ 4 (:5672, devpulse.domain.events)"]
    MinIO["MinIO S3 (:9000, devpulse-attachments)"]

    Browser -- "dev: /api/* | prod: Nginx" --> Backend
    Browser -- "dev: /analytics/* | prod: Nginx" --> Analytics
    Browser <-- "STOMP /ws" --> Backend
    Nginx --> Backend
    Nginx --> Analytics

    Backend -- "JPA + HikariCP" --> PG_Pub
    Backend -- "AWS SDK S3" --> MinIO
    Backend -- "OutboxPublisher (publisher confirms)" --> RMQ

    RMQ -- "devpulse.notifications.queue" --> Backend
    RMQ -- "devpulse.domain.events.queue" --> Backend
    RMQ -- "devpulse.analytics.queue" --> Analytics
    Analytics -- "SQLAlchemy Async + asyncpg" --> PG_Ana
    Analytics -- "GET /api/v1/workspaces/{id} (RBAC check)" --> Backend
```

### PostgreSQL Schemas & Data Ownership
- **`public` schema (owned by `devpulse-backend` via Flyway `V1`–`V20`):** `users`, `refresh_tokens`, `workspaces`, `workspace_members`, `projects`, `issues`, `issue_labels`, `issue_label_assignments`, `sprints`, `sprint_issues`, `issue_comments`, `issue_activities`, `issue_attachments`, `storage_cleanup_tasks`, `outbox_events`, `notifications`, `github_installations`, `github_app_install_states`, `github_repositories`, `github_webhook_deliveries`, `github_webhook_retry_history`, `github_issue_references`, `rate_limit_buckets`.
- **`analytics` schema (owned by `devpulse-analytics` via Alembic `0001`–`0003`):** `processed_events`, `workspaces`, `projects`, `issues`, `issue_status_history`, `issue_assignee_history`, `sprints`, `sprint_issues`, `sprint_issue_history`, plus staging/rebuild/reconciliation tracking tables (`rebuild_runs`, `reconciliation_runs`, `*_staging`).
- **Shared-database coordination:** Both schemas live in the same PostgreSQL database (`devpulse`) in production (`docker-compose.prod.yml`) so `devpulse-analytics` can verify database identity (`Phase 16.22`) and coordinate advisory locks (`pg_advisory_lock`) during rebuilds and outbox retention without distributed two-phase commit.

---

## 2. Backend Deep Dive (`devpulse-backend`)

### Modular Monolith & Dependency Injection
- Organized by domain package (`auth`, `workspace`, `project`, `issue`, `sprint`, `kanban`, `github`, `outbox`, `notification`, `websocket`, `config`), using constructor injection throughout Spring `@Service`, `@Repository`, and `@RestController` beans.
- **Why constructor injection?** Guarantees immutable required dependencies, fail-fast startup wiring, and clean unit testing with Mockito (`WorkspaceServiceDeletionTest`, `ProjectServiceDeletionTest`, `IssueServiceDeletionTest`) without needing field injection or a Spring context.

### Authentication, JWT, Refresh Cookies & Session Handling
- **Access tokens:** Short-lived HMAC-SHA256 (`HS256`) JWTs (`TokenService`, `JwtConfig`, issuer `devpulse-backend`) stored **only in memory** on the frontend (`authStore` / `tokenStorage`)—never `localStorage`—to eliminate XSS token exfiltration from web storage.
- **Refresh tokens:** Opaque tokens hashed and stored in `refresh_tokens` (`V2`), delivered via `HTTP-only`, `SameSite` (`Lax` by default, `AUTH_COOKIE_SECURE=true` in prod) cookies. Refresh rotates the token (`POST /api/v1/auth/refresh`), invalidating the previous token.
- **CSRF defense on cookie endpoints:** `CookieCsrfOriginFilter` runs before `BearerTokenAuthenticationFilter` and validates `Origin` / `Referer` headers against `CORS_ALLOWED_ORIGINS` on `POST /api/v1/auth/refresh` and `POST /api/v1/auth/logout`.
- **Active user enforcement:** `ActiveUserJwtFilter` runs after `BearerTokenAuthenticationFilter` and checks `UserRepository` so deactivated/deleted users cannot continue using an unexpired JWT.

### Workspace Isolation & RBAC
- Every workspace-scoped service invokes `WorkspaceAuthorizationService` (`requireMembership`, `requireMaintainerOrAdmin`, `requireAdmin`) using `(workspaceId, userId)` from the authenticated `Jwt` subject.
- **Three roles:** `ADMIN` (full control including member/role management and workspace deletion), `MAINTAINER` (projects, sprints, GitHub connections, issues), `MEMBER` (read-only on settings/projects/sprints/GitHub; creates/comments/updates issues).
- **Final-admin protection:** Demoting or removing the last `ADMIN` in a workspace is blocked with `409 Conflict` (`Cannot demote the final workspace admin`), preventing orphaned workspaces.
- **Non-enumeration:** Unauthorized workspace access returns consistent `403`/`404` responses via `RestAccessDeniedHandler` and domain exception handlers without leaking internal stack traces.

### Database Transactions, Locking & Flyway Migrations
- **Flyway (`V1`–`V20`):** Runs automatically on startup with `spring.jpa.hibernate.ddl-auto=validate`, guaranteeing Hibernate entities never drift from SQL migrations.
- **Concurrency & locking:**
  - `WorkspaceService` uses `findByIdForUpdate` (`PESSIMISTIC_WRITE`) and `TransactionTemplate` retry loops for slug uniqueness.
  - `GitHubWebhookWorker` and `StorageCleanupWorker` claim queued rows using PostgreSQL `FOR UPDATE SKIP LOCKED` combined with a per-claim `claim_token` UUID so multiple worker replicas never double-process a row.
  - `V15` (`uq_github_webhook_retry_queued`) and `V17` (`uq_github_installations_workspace_non_deleted`) enforce invariants with PostgreSQL partial unique indexes.

### API Validation & Exception Handling
- DTOs use Jakarta Bean Validation (`@Valid`, `@NotBlank`, `@Size`, `@Pattern`) at controller boundaries.
- Domain-scoped `@RestControllerAdvice` handlers (`WorkspaceExceptionHandler`, `ProjectExceptionHandler`, `IssueExceptionHandler`, `SprintExceptionHandler`, `GitHubExceptionHandler`) map domain exceptions to structured JSON error payloads with HTTP status (`400`, `401`, `403`, `404`, `409`, `422`, `429`, `502`).

### MinIO Attachment Lifecycle
- `IssueAttachmentController` (`POST`, `GET`, `GET /{id}/download`, `DELETE`) delegates to `IssueAttachmentService` and `MinioAttachmentStorageService` (AWS SDK S3 `2.31.12` with `pathStyleAccessEnabled(true)`).
- Uploads compute SHA-256 checksums, stream to MinIO, and persist metadata in `issue_attachments` (`V6`).
- **Deletion safety:** Deleting an attachment or parent project marks metadata deleted and writes a `storage_cleanup_tasks` (`V13`) row in the **same transaction**. `StorageCleanupWorker` and `PendingDeletionReconciler` asynchronously delete the MinIO object with retries, health reporting (`StorageCleanupHealthIndicator`), and retention cleanup (`StorageCleanupRetentionJob`).

---

## 3. Event-Driven Architecture

### RabbitMQ Topology (`RabbitMqOutboxConfig` & `OutboxProperties`)
- **Topic Exchange:** `devpulse.domain.events` (durable).
- **Dead-Letter Exchange & Queue:** `devpulse.domain.events.dlx` (direct) → `devpulse.domain.events.dlq` (`routingKey: devpulse.dead-letter`).
- **Three Independent Consumer Queues bound with `devpulse.#` / domain patterns:**
  1. `devpulse.domain.events.queue` → `DomainEventWebSocketBridge` (STOMP fanout to `/topic/workspaces/{workspaceId}/events`).
  2. `devpulse.notifications.queue` → `NotificationConsumer` (persists `notifications` rows and pushes to `/user/queue/notifications`).
  3. `devpulse.analytics.queue` → `devpulse-analytics` `RabbitMQConsumer` (`aio-pika`, with its own `devpulse.analytics.dlx` / `devpulse.analytics.dlq`).

### Transactional Outbox, Ordering & Idempotency
- **Outbox (`OutboxEventService` + `OutboxPublisher`):** Domain services persist an `OutboxEvent` (`V8`, `V19`) inside the **same PostgreSQL transaction** as the business entity. `OutboxPublisher` polls pending rows (`FOR UPDATE SKIP LOCKED`), publishes via `RabbitTemplate` with **publisher confirms** (`correlated` + `mandatory=true`) and `confirmTimeoutSeconds=5`, marks `PUBLISHED`, or schedules exponential backoff (`5s` up to `300s`, max `5` attempts) + stale-lock recovery (`lockTimeoutSeconds=60`).
- **Aggregate Sequence (`V19`):** `outbox_events` includes `aggregate_sequence` per `(aggregate_type, aggregate_id)` so consumers can resolve deterministic ordering even when messages arrive out of order or share identical `occurred_at` timestamps.
- **Idempotency:** `devpulse-analytics` records every processed `event_id` in `analytics.processed_events` inside the same async DB transaction as the projection update; duplicate deliveries are skipped idempotently.

### Realistic Failure Scenarios & How DevPulse Handles Them
1. **RabbitMQ is down when a user creates or transitions an issue:**
   - The PostgreSQL transaction commits both the issue and the `outbox_events` row (`PENDING`). `OutboxPublisher` fails to publish, records the error, and retries with exponential backoff until RabbitMQ recovers—zero lost events.
2. **Backend crashes after publishing to RabbitMQ but before marking `PUBLISHED`:**
   - The stale-lock recovery job (`recoveryIntervalMs=30000`, `lockTimeoutSeconds=60`) reclaims the locked row and re-publishes; downstream consumers (`analytics.processed_events` and `EventDeduplicator`) deduplicate by `event_id`.
3. **Out-of-order delivery (`ISSUE_UPDATED` arrives before `ISSUE_CREATED`, or `ISSUE_DELETED` arrives early):**
   - `devpulse-analytics/events/processor.py` compares `(aggregate_sequence, occurred_at)` and preserves tombstones (`deleted_at`) so late/stale events never resurrect deleted entities or overwrite newer state.
4. **Poison message in `devpulse-analytics`:**
   - `RabbitMQConsumer` retries up to `rabbitmq_max_retries=3` with backoff (`0.5s`), then nacks without requeue so RabbitMQ routes the message to `devpulse.analytics.dlq` without blocking healthy events.

---

## 4. Frontend Deep Dive (`devpulse-frontend`)

- **Feature-First Architecture:** `src/features/{auth,workspace,projects,issues,sprints,notifications,analytics,github,realtime}` isolates API clients, React Query keys/hooks, helpers, and components per domain, backed by shared primitives in `src/components/ui` and `src/api`.
- **Typed API Contracts:** Strict TypeScript interfaces in `src/types/` mirror backend Java records and FastAPI Pydantic schemas.
- **TanStack React Query & Targeted Invalidation:** Domain query keys (`issueKeys`, `issueAttachmentKeys`, `issueCommentKeys`, `issueActivityKeys`, `sprintKeys`, `projectKeys`, `githubKeys`) are invalidated cleanly on mutations and WebSocket events.
- **Single-Flight `401` Refresh (`src/api/client.ts` & `analyticsClient.ts`):** When concurrent requests receive `401`, they share one in-flight `refreshSession()` promise guarded by a session-epoch counter so only a single `POST /api/v1/auth/refresh` call executes, preventing refresh-token rotation races.
- **STOMP WebSocket Sync (`WebSocketManager` + `workspace-event-router.ts`):** Connects to `/ws` with Bearer token, deduplicates `eventId`s via `EventDeduplicator`, and invalidates affected React Query keys instead of mutating cache state from raw WS payloads.
- **Error Handling & Responsive Design:** `ErrorBoundary` catches render crashes without exposing stack traces; `normalizeApiError` formats backend/analytics errors consistently; Tailwind CSS v4 layouts adapt across Desktop (`1440×900`), Tablet (`768×1024`), and Mobile (`375×812`) with a slide-over navigation drawer.

---

## 5. Analytics Engineering (`devpulse-analytics`)

- **Why FastAPI + `analytics` schema?** Keeps heavy analytical aggregations off OLTP tables, demonstrates polyglot event-driven architecture over RabbitMQ, and enforces strict schema ownership via Alembic (`0001_initial`, `0002_rebuild_reconcile`, `0003_ordering_handoff`).
- **Six Metrics (`analytics/calculator.py`):**
  1. **Sprint Velocity:** Planned vs. completed issues per sprint (`COMPLETED` / `ACTIVE` / `PLANNED`).
  2. **Sprint Burndown:** Daily actual remaining vs. ideal linear remaining work across sprint start/end dates, accounting for scope additions/removals (`sprint_issue_history`).
  3. **Throughput:** Completed issues bucketed over a configurable date range (deduplicating reopened/re-completed issues).
  4. **Cycle Time:** Average and median hours from `IN_PROGRESS` to `DONE` using `issue_status_history`.
  5. **Team Workload:** Open issues grouped by assignee (and unassigned), status, and priority.
  6. **Bottlenecks:** Open issues exceeding configurable hour thresholds per status (`TODO` 72h, `IN_PROGRESS` 48h, `IN_REVIEW` 24h).
- **Cross-Service Auth:** Verifies `HS256` JWT locally (`core/security.py`), then calls `BACKEND_AUTH_VERIFY_URL` (`GET /api/v1/workspaces/{workspaceId}`) to enforce real-time workspace membership (translating `403`/`404` to `404` to prevent workspace ID enumeration).
- **Rebuild & Reconciliation (`services/rebuild_service.py`, `reconciliation_service.py`):** Supports admin-key-protected full or workspace-scoped rebuilds using staging tables, PostgreSQL advisory locks, and snapshot watermark handoff so live projections are preserved if a rebuild fails.

---

## 6. DevOps, Security & Reliability

- **Containers & Production Compose (`docker-compose.prod.yml`):** Only `frontend` (Nginx unprivileged `:8080` mapped to `${DEVPULSE_PUBLIC_PORT:-80}`) exposes a host port. `postgres`, `rabbitmq`, `minio`, `backend`, `analytics-migrate` (one-shot `restart: "no"`), and `analytics` run on an isolated `devpulse_internal` bridge network. Nginx proxies `/api/`, `/ws`, `/analytics/` and returns `404` for `/actuator`, `/metrics`, and `/analytics/metrics`.
- **Unified CI Workflow (`.github/workflows/ci.yml`):** Six parallel jobs on `ubuntu-latest`: `backend-test` (Java 21 + isolated Postgres/RabbitMQ/MinIO), `frontend-test` (Node 22 + Vitest/ESLint/Vite build), `analytics-test` (Python 3.12 + dual Postgres 17 + RabbitMQ + Flyway + Alembic + `pytest`), `migration-verification`, `container-build` (Compose validation + Buildx), and `security-and-consistency` (`actionlint`, `gitleaks --redact`, `npm audit --audit-level=high`, `pip-audit`, Trivy `HIGH,CRITICAL`).
- **Supply-Chain Hardening:** Every GitHub Action `uses:` is pinned to a 40-character commit SHA; every CI and production base image is pinned to a verified multi-arch (`linux/amd64` + `linux/arm64`) `@sha256:` digest; release binaries (`actionlint`, `gitleaks`) are SHA256-verified.
- **Secret Validation:** `ProductionConfigValidator` (Java) and `Settings.validate_production_config` (Python) fail fast at startup if `prod`/`production` mode detects missing or placeholder secrets (`replace-with-`, `change-me`, dev defaults).
- **Distributed Rate Limiting (`V20`):** `PostgresRateLimiterService` + `RateLimitFilter` enforce fixed-window limits using atomic `INSERT INTO rate_limit_buckets ... ON CONFLICT DO UPDATE RETURNING request_count`, coordinating across backend replicas without requiring Redis.
- **Correlation IDs & Observability:** `RequestCorrelationFilter` (Java) and request-ID middleware (Python `core/logging.py`) propagate `X-Request-Id` into structured logs (`[%X{requestId:-none}]`) and error responses; Actuator exposes `/actuator/health/liveness`, `/readiness`, and `/actuator/prometheus`.

---

## 7. Interview Question Bank (90 Questions)

### A. Foundational Questions (30)

1. **F1. What problem does DevPulse solve?**
   - **Concise Answer:** DevPulse unifies issue tracking, sprint planning, file attachments, real-time notifications, and delivery analytics in one multi-tenant platform.
   - **Deeper Technical Explanation:** Teams often stitch together separate tools, causing dual-write drift and inconsistent permissions. DevPulse keeps OLTP mutations transactional in Spring Boot (`public`) and derives analytics asynchronously (`analytics`).
   - **Implementation Area:** `README.md`, `devpulse-backend`, `devpulse-analytics`, `devpulse-frontend`.
   - **Likely Follow-ups:** Who are the primary user roles? How do you prevent analytics from slowing down issue updates?

2. **F2. Why did you choose a modular monolith for `devpulse-backend` instead of microservices?**
   - **Concise Answer:** A modular monolith gives strong ACID transactions across workspaces, projects, issues, and sprints without distributed-transaction overhead.
   - **Deeper Technical Explanation:** Domain packages (`auth`, `workspace`, `project`, `issue`, `sprint`, `github`, `outbox`, `notification`, `websocket`) enforce clean boundaries while sharing one PostgreSQL transaction for entity writes and `outbox_events`.
   - **Implementation Area:** `devpulse-backend/src/main/java/com/devpulse/backend/`.
   - **Likely Follow-ups:** When would you split a module out? How do you keep modules decoupled?

3. **F3. How is multi-tenancy modeled in DevPulse?**
   - **Concise Answer:** Shared database and schema with a mandatory `workspace_id` tenant boundary enforced on every query and endpoint.
   - **Deeper Technical Explanation:** `WorkspaceAuthorizationService` verifies `workspace_members` for the authenticated `Jwt` subject before any workspace, project, issue, sprint, or GitHub operation executes.
   - **Implementation Area:** `workspace/service/WorkspaceAuthorizationService.java`, `V1__initial_schema.sql`.
   - **Likely Follow-ups:** Why shared schema over schema-per-tenant? How do you prevent IDOR?

4. **F4. What are the three workspace roles and what can each do?**
   - **Concise Answer:** `ADMIN` (full control), `MAINTAINER` (projects, sprints, GitHub links), and `MEMBER` (issues, comments, attachments, read-only settings/projects/sprints).
   - **Deeper Technical Explanation:** RBAC is enforced server-side in service methods and mirrored in the React UI by hiding mutation controls from `MEMBER` users.
   - **Implementation Area:** `workspace/`, `project/`, `sprint/`, `github/`, `devpulse-frontend/src/features/`.
   - **Likely Follow-ups:** What happens if the last `ADMIN` tries to leave or demote themselves?

5. **F5. How does authentication work end-to-end?**
   - **Concise Answer:** Users log in with BCrypt-hashed passwords to receive an in-memory `HS256` JWT access token and an HTTP-only rotating refresh cookie.
   - **Deeper Technical Explanation:** Keeping access tokens in memory mitigates XSS theft from `localStorage`, while the HTTP-only refresh cookie lets `POST /api/v1/auth/refresh` silently restore sessions on page reload.
   - **Implementation Area:** `auth/security/TokenService.java`, `V2__create_refresh_tokens.sql`, `devpulse-frontend/src/api/client.ts`.
   - **Likely Follow-ups:** Why not store the JWT in `localStorage`? How do you protect cookie-based refresh from CSRF?

6. **F6. Why does `devpulse-backend` use constructor injection?**
   - **Concise Answer:** Constructor injection makes required dependencies explicit, immutable (`final`), and easy to unit-test with Mockito without a Spring container.
   - **Deeper Technical Explanation:** Circular dependencies fail fast at startup, and pure unit tests like `WorkspaceServiceDeletionTest` instantiate services directly with mocks.
   - **Implementation Area:** All `@Service` and `@RestController` classes in `devpulse-backend`.
   - **Likely Follow-ups:** When is `@Autowired` still needed?

7. **F7. What is Flyway's role in `devpulse-backend`?**
   - **Concise Answer:** Flyway manages versioned SQL schema migrations (`V1`–`V20`) for the `public` schema, paired with Hibernate `ddl-auto=validate`.
   - **Deeper Technical Explanation:** Setting `ddl-auto=validate` ensures JPA entity mappings match the exact SQL migrations at startup rather than letting Hibernate auto-mutate production tables.
   - **Implementation Area:** `devpulse-backend/src/main/resources/db/migration/`, `application.properties`.
   - **Likely Follow-ups:** How do you roll back a failed Flyway migration in production?

8. **F8. What is Alembic's role in `devpulse-analytics`?**
   - **Concise Answer:** Alembic manages schema migrations (`0001`–`0003`) exclusively for the `analytics` schema.
   - **Deeper Technical Explanation:** Separating `DATABASE_SCHEMA=analytics` from Flyway's `public` schema prevents migration history collisions (`flyway_schema_history` vs `analytics.alembic_version`).
   - **Implementation Area:** `devpulse-analytics/alembic/versions/`.
   - **Likely Follow-ups:** Why run Alembic in a one-shot `analytics-migrate` container instead of app startup?

9. **F9. How are issue keys like `QACORE-1` generated and scoped?**
   - **Concise Answer:** Each project has a unique `project_key` within its workspace, and issues receive sequential per-project numbers formatted as `<PROJECT_KEY>-<NUMBER>`.
   - **Deeper Technical Explanation:** Scoping keys by project makes references human-readable in comments, sprints, and GitHub commit/PR linking.
   - **Implementation Area:** `project/`, `issue/service/IssueService.java`, `V3__create_issues_and_labels.sql`.
   - **Likely Follow-ups:** How do you prevent duplicate issue numbers under concurrency?

10. **F10. What issue statuses exist in DevPulse?**
    - **Concise Answer:** `BACKLOG`, `TODO`, `IN_PROGRESS`, `IN_REVIEW`, `DONE`, and `CANCELLED`.
    - **Deeper Technical Explanation:** New issues start in `BACKLOG`, and valid transitions are enforced by backend workflow rules and reflected in `issue-status-transitions.ts` on the frontend.
    - **Implementation Area:** `issue/`, `devpulse-frontend/src/features/issues/lib/issue-status-transitions.ts`.
    - **Likely Follow-ups:** How are status changes used by Cycle Time and Bottlenecks analytics?

11. **F11. How does sprint lifecycle management work?**
    - **Concise Answer:** Sprints progress from `PLANNED` to `ACTIVE` to `COMPLETED`, with backlog issues assigned before or during the sprint.
    - **Deeper Technical Explanation:** Completing a sprint transitions the sprint state and emits `SPRINT_COMPLETED` via the outbox, while preserving historical sprint-issue records for velocity and burndown reporting.
    - **Implementation Area:** `sprint/service/SprintService.java`, `V4__create_sprints.sql`.
    - **Likely Follow-ups:** What happens to unfinished issues when a sprint completes?

12. **F12. How are issue comments and activity history separated?**
    - **Concise Answer:** `issue_comments` stores mutable user discussions, while `issue_activities` stores an immutable chronological audit log of all issue events.
    - **Deeper Technical Explanation:** Every status change, priority change, comment creation/edit, attachment event, and GitHub commit/PR link appends an `issue_activities` entry (`V5`).
    - **Implementation Area:** `issue/service/`, `issue-comments-section.tsx`, `issue-activity-timeline.tsx`.
    - **Likely Follow-ups:** Who is allowed to edit or delete a comment?

13. **F13. Why does DevPulse use MinIO for attachments instead of PostgreSQL BLOBs?**
    - **Concise Answer:** Object storage (S3-compatible MinIO) keeps large binary payloads out of PostgreSQL buffers, backups, and WAL logs.
    - **Deeper Technical Explanation:** PostgreSQL stores only lightweight metadata (`original_filename`, `content_type`, `file_size`, `checksum_sha256`, storage key) in `issue_attachments` (`V6`).
    - **Implementation Area:** `issue/attachment/service/MinioAttachmentStorageService.java`.
    - **Likely Follow-ups:** How do you avoid orphaned MinIO objects when an issue or project is deleted?

14. **F14. What is the difference between `application.properties` and `application-dev.properties`?**
    - **Concise Answer:** `application.properties` holds shared defaults and environment placeholders, while `application-dev.properties` provides local fallback values only under the `dev` Spring profile.
    - **Deeper Technical Explanation:** Keeping local secrets out of `application.properties` ensures `application-prod.properties` + `ProductionConfigValidator` fail fast if real secrets are omitted in production.
    - **Implementation Area:** `devpulse-backend/src/main/resources/`, `config/ProductionConfigValidator.java`.
    - **Likely Follow-ups:** What happens if someone runs `prod` with a `devpulse-local-dev-` secret?

15. **F15. How does `devpulse-frontend` manage server state vs. UI state?**
    - **Concise Answer:** TanStack React Query manages server state (caching, loading/error states, invalidation), while React `useState` manages local UI state (modals, form inputs).
    - **Deeper Technical Explanation:** Separating server state from component state prevents stale manual Redux-style duplication and enables targeted refetching on WebSocket events.
    - **Implementation Area:** `devpulse-frontend/src/features/*/hooks/`.
    - **Likely Follow-ups:** Why not push full entity payloads over WebSocket directly into React Query cache?

16. **F16. How does `devpulse-frontend` validate forms?**
    - **Concise Answer:** Pure validation helpers (e.g., `issue-form-helpers.ts`, `issue-comment-helpers.ts`) validate inputs client-side before calling the API, backed by Bean Validation on the server.
    - **Deeper Technical Explanation:** Client validation gives instant feedback (e.g., empty sprint dates or 0-byte / >10 MB attachments), while server `@Valid` guarantees integrity regardless of caller.
    - **Implementation Area:** `devpulse-frontend/src/features/*/lib/`, backend DTOs.
    - **Likely Follow-ups:** How are backend `400`/`422` validation errors rendered in forms?

17. **F17. What is RabbitMQ used for in DevPulse?**
    - **Concise Answer:** RabbitMQ decouples domain event producers from three asynchronous consumers: WebSocket broadcast, persistent notifications, and analytics projections.
    - **Deeper Technical Explanation:** Using a topic exchange (`devpulse.domain.events`) allows multiple independent queues to subscribe to `devpulse.#` or domain-specific routing keys without coupling.
    - **Implementation Area:** `outbox/config/RabbitMqOutboxConfig.java`, `devpulse-analytics/consumers/rabbitmq_consumer.py`.
    - **Likely Follow-ups:** Why use RabbitMQ instead of calling FastAPI and WebSockets synchronously in the controller?

18. **F18. What is STOMP and why use it over raw WebSockets?**
    - **Concise Answer:** STOMP adds structured pub/sub destinations (`/topic/...`, `/user/queue/...`), headers, and heartbeats on top of WebSockets.
    - **Deeper Technical Explanation:** Spring's `SimpMessagingTemplate` and `@stomp/stompjs` let DevPulse route workspace broadcasts and user-specific notifications cleanly with built-in reconnects.
    - **Implementation Area:** `websocket/`, `devpulse-frontend/src/api/websocket-manager.ts`.
    - **Likely Follow-ups:** How are WebSocket connections authenticated?

19. **F19. How does `devpulse-frontend` route `/api` and `/analytics` in dev vs. prod?**
    - **Concise Answer:** In dev, Vite proxies or targets `:8080` and `:8000` (`VITE_API_BASE_URL`, `VITE_ANALYTICS_BASE_URL=/analytics`); in prod, Nginx proxies `/api/`, `/ws`, and `/analytics/` behind port `8080`.
    - **Deeper Technical Explanation:** Routing everything through one origin in production eliminates CORS complexity and keeps internal services off the public network.
    - **Implementation Area:** `devpulse-frontend/vite.config.ts`, `devpulse-frontend/nginx.conf`.
    - **Likely Follow-ups:** Why does `nginx.conf` explicitly return `404` for `/actuator` and `/metrics`?

20. **F20. What are the six analytics metrics DevPulse computes?**
    - **Concise Answer:** Sprint Velocity, Sprint Burndown, Throughput, Cycle Time, Team Workload, and Bottlenecks.
    - **Deeper Technical Explanation:** Each metric is computed in `devpulse-analytics/analytics/calculator.py` from projection tables (`issues`, `sprints`, `issue_status_history`, `sprint_issue_history`) in the `analytics` schema.
    - **Implementation Area:** `devpulse-analytics/analytics/calculator.py`, `devpulse-analytics/api/v1/`.
    - **Likely Follow-ups:** Which metrics rely on history tables vs. current-state tables?

21. **F21. How does `devpulse-analytics` verify that a user belongs to a workspace?**
    - **Concise Answer:** It decodes the `HS256` JWT locally, then calls `BACKEND_AUTH_VERIFY_URL` (`GET /api/v1/workspaces/{workspaceId}`) with the user's Bearer token.
    - **Deeper Technical Explanation:** Delegating membership verification to the backend avoids duplicating `workspace_members` into `analytics` and guarantees immediate consistency when a member is removed.
    - **Implementation Area:** `devpulse-analytics/core/security.py` (`BackendHttpWorkspaceAccessVerifier`).
    - **Likely Follow-ups:** Why return `404` when the backend returns `403`?

22. **F22. What happens when a project has no analytics projection yet?**
    - **Concise Answer:** `devpulse-analytics` returns `404`, and the frontend renders a non-fatal `"Analytics projection unavailable"` card per metric with a Retry button.
    - **Deeper Technical Explanation:** Isolating errors per analytics card ensures an analytics outage or unbackfilled project never breaks core issue or sprint workflows.
    - **Implementation Area:** `devpulse-frontend/src/features/analytics/analytics-page.tsx`.
    - **Likely Follow-ups:** How do you populate projections for a project created while analytics was down?

23. **F23. How are GitHub commits and pull requests linked to DevPulse issues?**
    - **Concise Answer:** Inbound GitHub `push` and `pull_request` webhooks are parsed for issue keys (e.g., `QACORE-1`) and stored in `github_issue_references` + `issue_activities`.
    - **Deeper Technical Explanation:** `GitHubWebhookWorker` matches branch names, commit messages, and PR titles/bodies against the project's issue key pattern.
    - **Implementation Area:** `github/service/GitHubWebhookWorker.java`, `GitHubIssueReferenceService.java`.
    - **Likely Follow-ups:** Does DevPulse backfill historical commits before the repo was connected?

24. **F24. What is the difference between Manual and GitHub App repository connection modes?**
    - **Concise Answer:** `MANUAL` stores user-entered repo metadata without GitHub API verification; `GITHUB_APP` authorizes an installation via GitHub OAuth/install callback and fetches verified repositories.
    - **Deeper Technical Explanation:** Manual mode acts as a local/fallback mode (`GITHUB_APP_ENABLED=false`), while `GITHUB_APP` mode uses RS256 App JWTs and installation tokens.
    - **Implementation Area:** `github/service/GitHubRepositoryService.java`, `github/app/`.
    - **Likely Follow-ups:** How does DevPulse handle a suspended or deleted GitHub App installation?

25. **F25. How are exceptions handled consistently in `devpulse-backend`?**
    - **Concise Answer:** Domain `@RestControllerAdvice` handlers convert typed exceptions into consistent JSON error responses with appropriate HTTP status codes.
    - **Deeper Technical Explanation:** `RestAuthenticationEntryPoint` and `RestAccessDeniedHandler` handle security `401`/`403` responses in the filter chain before controllers are even reached.
    - **Implementation Area:** `auth/security/RestAuthenticationEntryPoint.java`, `*ExceptionHandler.java`.
    - **Likely Follow-ups:** Why do you need both `RestAccessDeniedHandler` and controller exception handlers?

26. **F26. How does `devpulse-frontend` prevent raw React crashes from showing blank screens?**
    - **Concise Answer:** An `ErrorBoundary` wraps the application and renders a user-friendly fallback with a retry action without leaking stack traces.
    - **Deeper Technical Explanation:** Tested directly in `app-smoke.test.tsx` (`renders ErrorBoundary fallback without raw stack traces and recovers on retry`).
    - **Implementation Area:** `devpulse-frontend/src/components/ui/`, `src/__tests__/app-smoke.test.tsx`.
    - **Likely Follow-ups:** What errors does `ErrorBoundary` not catch?

27. **F27. Why does `devpulse-backend` use `HikariCP` pool tuning in `application.properties`?**
    - **Concise Answer:** Explicit `maximum-pool-size`, `minimum-idle`, `connection-timeout`, and `max-lifetime` prevent connection exhaustion under concurrent requests and background workers.
    - **Deeper Technical Explanation:** Combined with `server.shutdown=graceful` (`30s`), in-flight HTTP requests and DB transactions finish cleanly before the pool closes.
    - **Implementation Area:** `devpulse-backend/src/main/resources/application.properties`.
    - **Likely Follow-ups:** What happens if `analytics` and `backend` share PostgreSQL `max_connections`?

28. **F28. How does `devpulse-frontend` handle pagination on issues, comments, and attachments?**
    - **Concise Answer:** List endpoints accept `page` and `size` parameters (clamped safely on both client and server) and return `PageResponse` metadata (`totalElements`, `totalPages`, `first`, `last`).
    - **Deeper Technical Explanation:** Clamping `size` (e.g., `MAX_SIZE = 100`) prevents unbounded queries from overwhelming the API or browser DOM.
    - **Implementation Area:** `issue-api.ts`, `issue-comment-api.ts`, `issue-attachment-api.ts`.
    - **Likely Follow-ups:** What happens to pagination if a user deletes the only item on page 2?

29. **F29. What health endpoints does DevPulse expose for orchestrators?**
    - **Concise Answer:** Backend exposes `/actuator/health/liveness` and `/readiness`; Analytics exposes `/health` and `/health/ready`; Nginx exposes `/healthz`.
    - **Deeper Technical Explanation:** Docker Compose `depends_on` with `condition: service_healthy` orders startup (`postgres`/`rabbitmq`/`minio` → `backend` → `analytics-migrate` → `analytics` → `frontend`).
    - **Implementation Area:** `docker-compose.prod.yml`, `api/health.py`, `nginx.conf`.
    - **Likely Follow-ups:** What is the difference between liveness and readiness probes?

30. **F30. How is `X-Request-Id` used across services?**
    - **Concise Answer:** `RequestCorrelationFilter` (Java) and request-ID middleware (Python) normalize/generate `X-Request-Id` and attach it to logs, MDC, and cross-service HTTP calls.
    - **Deeper Technical Explanation:** `devpulse-analytics` forwards `X-Request-Id` when calling `BACKEND_AUTH_VERIFY_URL`, enabling end-to-end log correlation across FastAPI and Spring Boot.
    - **Implementation Area:** `config/RequestCorrelationFilter.java`, `devpulse-analytics/core/logging.py`, `core/security.py`.
    - **Likely Follow-ups:** Why normalize incoming `X-Request-Id` headers?

---

### B. Intermediate Questions (25)

1. **I1. How does the `apiClient` single-flight refresh mechanism work?**
   - **Concise Answer:** Concurrent `401` responses await one shared `refreshSession` promise, and a session-epoch counter prevents stale refreshes from overwriting a newer login or logout.
   - **Deeper Technical Explanation:** Without single-flight coordination, 5 parallel queries returning `401` would fire 5 `POST /api/v1/auth/refresh` calls; with token rotation, the 2nd–5th calls would fail and log the user out.
   - **Implementation Area:** `devpulse-frontend/src/api/client.ts`, `analyticsClient.ts`.
   - **Likely Follow-ups:** How does `analyticsClient` share the same refresh flow as `apiClient`?

2. **I2. How does `CookieCsrfOriginFilter` protect `/api/v1/auth/refresh` and `/logout`?**
   - **Concise Answer:** It checks `Origin` (and `Referer` fallback) on `POST` requests to those two cookie-authenticated endpoints against `CORS_ALLOWED_ORIGINS`.
   - **Deeper Technical Explanation:** Because refresh cookies are sent automatically by browsers, `SameSite=Lax` plus strict origin verification blocks cross-site form/fetch CSRF attacks even on `http://localhost` dev setups.
   - **Implementation Area:** `auth/security/CookieCsrfOriginFilter.java`.
   - **Likely Follow-ups:** Why only filter those two endpoints instead of all `POST` endpoints?

3. **I3. Why does `ActiveUserJwtFilter` query `UserRepository` on every authenticated request?**
   - **Concise Answer:** Stateless JWTs cannot be revoked until expiry; checking user active status ensures disabled/deleted accounts lose access immediately.
   - **Deeper Technical Explanation:** Placed after `BearerTokenAuthenticationFilter`, it reads the validated `Jwt` subject and rejects inactive users via `RestAuthenticationEntryPoint`.
   - **Implementation Area:** `auth/security/ActiveUserJwtFilter.java`.
   - **Likely Follow-ups:** What is the performance trade-off of a DB lookup per request, and how would you cache it?

4. **I4. How does `PostgresRateLimiterService` work without Redis?**
   - **Concise Answer:** It executes an atomic PostgreSQL `INSERT INTO rate_limit_buckets ... ON CONFLICT DO UPDATE SET request_count = request_count + 1 RETURNING request_count` per fixed time window.
   - **Deeper Technical Explanation:** Using a shared `rate_limit_buckets` table (`V20`) coordinates limits across multiple backend instances while avoiding an extra Redis dependency in the stack.
   - **Implementation Area:** `auth/security/PostgresRateLimiterService.java`, `RateLimitFilter.java`, `V20__create_rate_limit_buckets.sql`.
   - **Likely Follow-ups:** What are the drawbacks of fixed-window vs. sliding-window rate limiting, and Postgres vs. Redis?

5. **I5. How does `WorkspaceService` handle slug collisions safely under concurrency?**
   - **Concise Answer:** It generates a normalized slug and retries in a bounded `TransactionTemplate` loop (`MAX_SLUG_ATTEMPTS`) if a unique-constraint violation occurs.
   - **Deeper Technical Explanation:** Updating a workspace uses `findByIdForUpdate` (`PESSIMISTIC_WRITE`) to serialize concurrent edits on the same workspace row.
   - **Implementation Area:** `workspace/service/WorkspaceService.java`.
   - **Likely Follow-ups:** Why use `TransactionTemplate` instead of `@Transactional` around the retry loop?

6. **I6. How does `MinioAttachmentStorageService` ensure safe downloads?**
   - **Concise Answer:** `IssueAttachmentController` streams via `StreamingResponseBody` with `ContentDisposition.attachment()`, UTF-8 filename, exact `Content-Length`, and `X-Content-Type-Options: nosniff`.
   - **Deeper Technical Explanation:** Forcing `attachment` disposition and `nosniff` prevents browsers from executing uploaded HTML/SVG/JS inline under the app's origin.
   - **Implementation Area:** `issue/attachment/controller/IssueAttachmentController.java`.
   - **Likely Follow-ups:** Why proxy downloads through Spring Boot instead of pre-signed MinIO URLs?

7. **I7. Explain the `storage_cleanup_tasks` workflow when deleting an attachment or project.**
   - **Concise Answer:** Deletion records `storage_cleanup_tasks` (`V13`) in the same DB transaction as metadata removal, and `StorageCleanupWorker` deletes the MinIO object asynchronously.
   - **Deeper Technical Explanation:** If MinIO is temporarily unreachable, the DB transaction still commits cleanly and `PendingDeletionReconciler` + `StorageCleanupWorker` retry until MinIO confirms deletion.
   - **Implementation Area:** `issue/attachment/service/StorageCleanupWorker.java`, `PendingDeletionReconciler.java`, `StorageOrphanScanService.java`.
   - **Likely Follow-ups:** How do you detect objects in MinIO that have no DB record (`StorageOrphanScanService`)?

8. **I8. How does `GitHubSignatureVerifier` validate incoming webhooks?**
   - **Concise Answer:** It computes HMAC-SHA256 over the **raw request body bytes** and compares against `X-Hub-Signature-256` using constant-time `MessageDigest.isEqual`.
   - **Deeper Technical Explanation:** Hashing raw bytes before Jackson deserialization avoids JSON formatting/whitespace mismatches, and constant-time comparison prevents timing side-channel attacks.
   - **Implementation Area:** `github/service/GitHubSignatureVerifier.java`, `GitHubWebhookController.java`.
   - **Likely Follow-ups:** What HTTP status is returned for an invalid signature vs. a duplicate delivery?

9. **I9. How does `GitHubWebhookWorker` prevent two replicas from processing the same webhook?**
   - **Concise Answer:** It claims rows using `FOR UPDATE SKIP LOCKED` and stamps a unique `claim_token` UUID; final status updates fence on that `claim_token`.
   - **Deeper Technical Explanation:** Even if a worker stalls past lock timeout and another worker reclaims the delivery, the stalled worker's commit fails the `claim_token` check.
   - **Implementation Area:** `github/service/GitHubWebhookWorker.java`, `V12__add_github_webhook_claim_token.sql`.
   - **Likely Follow-ups:** How are manual retries of `FAILED` deliveries audited?

10. **I10. How does `V17` enforce one active GitHub App installation per workspace?**
    - **Concise Answer:** A PostgreSQL partial unique index (`uq_github_installations_workspace_non_deleted` on `workspace_id WHERE status <> 'DELETED'`) enforces it at the DB level.
    - **Deeper Technical Explanation:** Partial unique indexes prevent race conditions during concurrent OAuth callbacks while still allowing historical `DELETED` installations to remain for auditability.
    - **Implementation Area:** `V17__enforce_one_github_installation_per_workspace.sql`.
    - **Likely Follow-ups:** Why not enforce this only in Java service code?

11. **I11. How does `GitHubInstallationTokenManager` manage installation access tokens?**
    - **Concise Answer:** It caches tokens in memory with striped locks and refreshes proactively inside a configurable buffer (`300s` default) without persisting them to PostgreSQL.
    - **Deeper Technical Explanation:** Avoiding DB persistence reduces secret exposure, and striped locking prevents thundering-herd token refreshes for the same installation.
    - **Implementation Area:** `github/app/GitHubInstallationTokenManager.java`, `GitHubAppJwtSigner.java`.
    - **Likely Follow-ups:** What happens on container restart? (Tokens are re-minted on demand using the RS256 App JWT.)

12. **I12. How does `OutboxPublisher` handle RabbitMQ acknowledgments?**
    - **Concise Answer:** It configures `publisher-confirm-type=correlated`, `publisher-returns=true`, and `mandatory=true`, waiting up to `confirmTimeoutSeconds=5` before marking an outbox row `PUBLISHED`.
    - **Deeper Technical Explanation:** Without publisher confirms, `convertAndSend` succeeding only means bytes entered the local TCP buffer—not that the RabbitMQ broker persisted the message.
    - **Implementation Area:** `outbox/publisher/OutboxPublisher.java`, `application.properties`.
    - **Likely Follow-ups:** What happens if the broker returns an unroutable message (`mandatory=true`)?

13. **I13. How does `WebSocketManager` avoid duplicate UI invalidations?**
    - **Concise Answer:** `EventDeduplicator` tracks recently seen `eventId`s on the client before `routeWorkspaceEvent` schedules React Query invalidations.
    - **Deeper Technical Explanation:** Reconnects or at-least-once RabbitMQ deliveries can emit the same `eventId` twice; deduplicating keeps React Query from thrashing REST refetches.
    - **Implementation Area:** `devpulse-frontend/src/api/websocket-manager.ts`, `features/realtime/lib/`.
    - **Likely Follow-ups:** How does `AnalyticsInvalidationScheduler` debounce rapid analytics invalidations?

14. **I14. How does `devpulse-analytics` compute Cycle Time accurately when issues are reopened?**
    - **Concise Answer:** `calculator.py` inspects `issue_status_history` chronologically, measuring from `IN_PROGRESS` to `DONE` while handling reopened cycles and excluding invalid/negative durations.
    - **Deeper Technical Explanation:** Using an append-only `issue_status_history` projection table rather than just `created_at`/`updated_at` preserves exact transition timestamps.
    - **Implementation Area:** `devpulse-analytics/analytics/calculator.py`, `tests/test_analytics_calculations.py`.
    - **Likely Follow-ups:** What if an issue skips `IN_PROGRESS` and goes `TODO` → `DONE`?

15. **I15. How does Throughput avoid double-counting reopened issues?**
    - **Concise Answer:** `calculator.py` deduplicates re-completed issues within the queried period rather than naively counting every `DONE` transition.
    - **Deeper Technical Explanation:** Verified in `test_throughput_deduplicates_recompleted_issues`.
    - **Implementation Area:** `devpulse-analytics/analytics/calculator.py`.
    - **Likely Follow-ups:** How does Sprint Burndown handle mid-sprint scope changes?

16. **I16. How does `devpulse-analytics` handle `ISSUE_DELETED` arriving before `ISSUE_CREATED`?**
    - **Concise Answer:** `events/processor.py` records a deleted tombstone row with its `aggregate_sequence` and `occurred_at`, rejecting older/lower-sequence `ISSUE_CREATED` or `ISSUE_UPDATED` events.
    - **Deeper Technical Explanation:** Verified in `test_deletion_before_creation_and_late_update_keeps_issue_deleted`.
    - **Implementation Area:** `devpulse-analytics/events/processor.py`.
    - **Likely Follow-ups:** How does this work for projects and sprints as well?

17. **I17. Why does `devpulse-analytics` have `alembic` run in `analytics-migrate` instead of the `analytics` container?**
    - **Concise Answer:** Running migrations in a one-shot container (`restart: "no"`) before `analytics` starts prevents multi-replica migration races and enforces least-privilege separation.
    - **Deeper Technical Explanation:** `ci.yml` (`container-build` job) explicitly asserts `! grep -E "alembic\s+upgrade\s+head" devpulse-analytics/Dockerfile`.
    - **Implementation Area:** `docker-compose.prod.yml`, `devpulse-analytics/Dockerfile`, `.github/workflows/ci.yml`.
    - **Likely Follow-ups:** What happens if `analytics-migrate` fails during deployment?

18. **I18. How does `devpulse-analytics` handle `HTTP_PROXY` issues in local environments?**
    - **Concise Answer:** `httpx.AsyncClient` honors `HTTP_PROXY`/`HTTPS_PROXY` by default; unsetting proxy vars ensures internal calls to `BACKEND_AUTH_VERIFY_URL` (`localhost:8080`) aren't blocked by a local proxy.
    - **Deeper Technical Explanation:** Discovered during Phase 17.6 when `uvicorn` inherited `HTTP_PROXY=http://127.0.0.1:55031`, causing `403` from the proxy -> `404` on `/analytics/*`.
    - **Implementation Area:** `devpulse-analytics/core/security.py`, `docs/DEMO_GUIDE.md`.
    - **Likely Follow-ups:** How would you harden `httpx.AsyncClient` in code against accidental proxy routing? (`trust_env=False` for internal service URLs.)

19. **I19. Why does `nginx.conf` set `proxy_read_timeout 3600s` on `/ws`?**
    - **Concise Answer:** Long-lived WebSocket connections idle between STOMP heartbeats and would otherwise be closed prematurely by Nginx's default 60s timeout.
    - **Deeper Technical Explanation:** Paired with `Upgrade $http_upgrade` and `Connection "upgrade"` headers and `10s` STOMP heartbeats.
    - **Implementation Area:** `devpulse-frontend/nginx.conf`.
    - **Likely Follow-ups:** Why does `nginx.conf` set `client_max_body_size 15m` on `/api/`?

20. **I20. How does `devpulse-backend` preserve client IP behind Nginx?**
    - **Concise Answer:** `server.forward-headers-strategy=native` with `TRUSTED_PROXY_CIDR_REGEX` parses `X-Forwarded-For` and `X-Forwarded-Proto` only from trusted internal bridge CIDRs.
    - **Deeper Technical Explanation:** Restricting trusted proxies prevents arbitrary clients from spoofing `X-Forwarded-For` to bypass `RateLimitFilter`.
    - **Implementation Area:** `application.properties`, `docker-compose.prod.yml`, `nginx.conf`.
    - **Likely Follow-ups:** Why does `nginx.conf` clear `Forwarded ""` and overwrite `X-Real-IP` / `X-Forwarded-For` with `$remote_addr`?

21. **I21. How are `devpulse-frontend` routes protected against unauthenticated access?**
    - **Concise Answer:** `ProtectedRoute` checks auth state (attempting silent `refreshSession` once on mount) and redirects unauthenticated users to `/login`.
    - **Deeper Technical Explanation:** Verified in `app-smoke.test.tsx` and Chrome E2E (`/workspaces` → `401` refresh → `/login`).
    - **Implementation Area:** `devpulse-frontend/src/app/router.tsx`, `src/features/auth/`.
    - **Likely Follow-ups:** How do you avoid flashing protected UI before the initial refresh finishes?

22. **I22. How does `devpulse-frontend` handle code-splitting for heavy chart libraries?**
    - **Concise Answer:** Analytics routes/pages are lazy-loaded so Recharts (~492 KB chunk) isn't downloaded on `/login` or `/issues`.
    - **Deeper Technical Explanation:** Confirmed by `vite build` output (`analytics-page-*.js` emitted as a separate chunk).
    - **Implementation Area:** `devpulse-frontend/src/app/router.tsx`.
    - **Likely Follow-ups:** What happens if a lazy chunk fails to load after a new deployment?

23. **I23. How does `OutboxRetentionJob` avoid deleting outbox rows needed by an active analytics rebuild?**
    - **Concise Answer:** `OutboxRetentionJob` respects `minimumRetentionHours` (`24h`) and `retentionHours` (`168h`), and coordinates with `devpulse-analytics` advisory locks in shared-DB topology.
    - **Deeper Technical Explanation:** Tested in `OutboxOrderingAndRetentionIntegrationTest` and `test_pg_retention_and_rebuild_startup_coordination_all_interleavings`.
    - **Implementation Area:** `outbox/service/OutboxRetentionJob.java`, `devpulse-analytics/services/rebuild_service.py`.
    - **Likely Follow-ups:** Why is `minimumRetentionHours` enforced even if someone configures a lower `retentionHours`?

24. **I24. Why does `ci.yml` spin up two PostgreSQL 17 containers in `analytics-test`?**
    - **Concise Answer:** To test Phase 16.22 cross-server/database topology validation (`PG_URL` vs `PG2_URL`) against real PostgreSQL instances.
    - **Deeper Technical Explanation:** `devpulse-analytics` verifies that `DATABASE_URL` and `PRIMARY_DATABASE_URL` point to the same PostgreSQL database before acquiring shared advisory locks.
    - **Implementation Area:** `.github/workflows/ci.yml`, `tests/test_phase_16_22_ordering_and_handoff.py`.
    - **Likely Follow-ups:** What happens if `analytics` and `primary` point to different databases on the same Postgres server?

25. **I25. What security scans run in `DevPulse CI`?**
    - **Concise Answer:** `actionlint` (workflow linting), `gitleaks --redact` (secret scanning), `npm audit --audit-level=high`, `pip-audit`, and Trivy filesystem scan (`HIGH,CRITICAL`, `ignore-unfixed: true`).
    - **Deeper Technical Explanation:** Every GitHub Action is pinned to a 40-char SHA and release binaries are SHA256-verified before execution.
    - **Implementation Area:** `.github/workflows/ci.yml` (`security-and-consistency` job).
    - **Likely Follow-ups:** Why set `ignore-unfixed: true` on Trivy in CI?

---

### C. Advanced System-Design & Reliability Questions (20)

1. **A1. Walk through the exact sequence of a state mutation from HTTP `PATCH` to all 3 downstream systems.**
   - **Concise Answer:** Spring Security → `WorkspaceAuthorizationService` → `@Transactional` entity update + `outbox_events` insert → commit → `OutboxPublisher` → RabbitMQ `devpulse.domain.events` → parallel delivery to notifications, STOMP bridge, and FastAPI analytics.
   - **Deeper Technical Explanation:** Because the `outbox_events` insert shares the PostgreSQL transaction, either both business state and event commit or neither does. `OutboxPublisher` uses publisher confirms, and consumers use `event_id` deduplication.
   - **Implementation Area:** `issue/service/IssueService.java`, `outbox/`, `notification/`, `websocket/`, `devpulse-analytics/`.
   - **Likely Follow-ups:** What is the end-to-end latency budget, and where can backpressure build up?

2. **A2. How does DevPulse guarantee deterministic projection state under out-of-order and duplicate RabbitMQ deliveries?**
   - **Concise Answer:** Every outbox event carries a monotonic per-aggregate `aggregate_sequence` (`V19`) and `event_id`; `devpulse-analytics` checks `processed_events` for `event_id` and compares `(aggregate_sequence, occurred_at)` before mutating projections.
   - **Deeper Technical Explanation:** Even when two updates occur in the same millisecond (`occurred_at` tie), `aggregate_sequence` breaks ties deterministically, and legacy envelopes without sequences cannot overwrite sequenced state.
   - **Implementation Area:** `V19__add_outbox_aggregate_sequence.sql`, `devpulse-analytics/events/processor.py`.
   - **Likely Follow-ups:** What happens if an entity is deleted before its creation event arrives?

3. **A3. Explain the Phase 16.22 analytics rebuild handoff and how it prevents lost or stale events during cutover.**
   - **Concise Answer:** Rebuild captures a primary `outbox_events` watermark, populates staging tables in batches, acquires a PostgreSQL advisory lock to swap/commit cleanly, and uses the watermark handoff position so post-snapshot live events aren't dropped or overwritten by pre-snapshot stragglers.
   - **Deeper Technical Explanation:** If any step fails, live projection tables remain untouched (`last_error` recorded on `rebuild_runs`), and `retry_rebuild` can resume safely.
   - **Implementation Area:** `devpulse-analytics/services/rebuild_service.py`, `alembic/versions/0002_*`, `0003_*`.
   - **Likely Follow-ups:** Why does rebuild require `analytics` and `public` to reside in the same PostgreSQL database?

4. **A4. How do you detect and recover from silent drift between `public` and `analytics`?**
   - **Concise Answer:** `reconciliation_service.py` compares primary `public` counts/states against `analytics` projections in bounded batches and records mismatches in `reconciliation_runs`, which operators can remediate via a scoped workspace rebuild.
   - **Deeper Technical Explanation:** Bounding `reconciliation_max_scan_rows` and `reconciliation_max_mismatches` prevents diagnostic scans from overloading PostgreSQL.
   - **Implementation Area:** `devpulse-analytics/services/reconciliation_service.py`.
   - **Likely Follow-ups:** When would you run reconciliation automatically vs. on demand?

5. **A5. How does `GitHubWebhookWorker` achieve at-least-once durability with `claim_token` fencing?**
   - **Concise Answer:** Workers claim `RECEIVED` rows with `FOR UPDATE SKIP LOCKED` + a fresh `claim_token` UUID; stale-lock recovery reclaims expired claims with a new token, and completion updates include `WHERE claim_token = :token`.
   - **Deeper Technical Explanation:** Fencing guarantees that a zombie worker waking up after GC pause or network stall cannot overwrite the state of a delivery already reclaimed and processed by another worker.
   - **Implementation Area:** `github/service/GitHubWebhookWorker.java`, `V11`, `V12`.
   - **Likely Follow-ups:** How do you handle `FAILED` deliveries that exceed `workerMaxAttempts`?

6. **A6. Compare `FOR UPDATE SKIP LOCKED` queue tables in PostgreSQL vs. Kafka/RabbitMQ for background jobs.**
   - **Concise Answer:** PostgreSQL `SKIP LOCKED` works well for low-to-medium volume durable work (`outbox_events`, `github_webhook_deliveries`, `storage_cleanup_tasks`) because it shares transactional state with business data, whereas RabbitMQ excels at multi-consumer fanout.
   - **Deeper Technical Explanation:** DevPulse uses both: `SKIP LOCKED` for transactional outbox/webhook/MinIO state machines, and RabbitMQ for decoupled pub/sub fanout across Java and Python.
   - **Implementation Area:** `outbox/`, `github/`, `issue/attachment/`.
   - **Likely Follow-ups:** At what throughput would polling `outbox_events` become a bottleneck, and how would you evolve it (e.g., Debezium CDC)?

7. **A7. How would you scale `devpulse-backend` horizontally to 3+ replicas?**
   - **Concise Answer:** HTTP auth is stateless (`HS256` JWT + DB refresh tokens), rate limiting uses shared `rate_limit_buckets` (`V20`), and background workers (`OutboxPublisher`, `GitHubWebhookWorker`, `StorageCleanupWorker`) use `SKIP LOCKED` + `claim_token`.
   - **Deeper Technical Explanation:** The main remaining single-node state is WebSocket/STOMP: `SimpleBroker` is in-memory per instance, so scaling STOMP across replicas would require replacing the in-memory broker with RabbitMQ's STOMP relay (`enableStompBrokerRelay`).
   - **Implementation Area:** `websocket/config/WebSocketConfig.java`, `PostgresRateLimiterService.java`.
   - **Likely Follow-ups:** What about `GitHubInstallationTokenManager`'s in-memory cache across replicas?

8. **A8. How do you prevent CSRF and XSS in DevPulse's auth design?**
   - **Concise Answer:** Access tokens live only in JS memory (XSS cannot read `localStorage`); refresh tokens live in `HTTP-only` `SameSite=Lax` cookies protected by `CookieCsrfOriginFilter` (`Origin`/`Referer` allowlist).
   - **Deeper Technical Explanation:** Security headers in `nginx.conf` (`X-Content-Type-Options: nosniff`, `X-Frame-Options: SAMEORIGIN`, `Referrer-Policy`) and `nosniff` + `Content-Disposition: attachment` on downloads add defense-in-depth.
   - **Implementation Area:** `CookieCsrfOriginFilter.java`, `nginx.conf`, `IssueAttachmentController.java`.
   - **Likely Follow-ups:** Would a CSP header break anything in `devpulse-frontend`, and how would you configure it?

9. **A9. Why does `GitHubAppInstallState` hash the OAuth state token with SHA-256 before storing it?**
   - **Concise Answer:** Storing only the SHA-256 digest of the single-use `state` token means a read-only database leak cannot be used to forge an installation callback.
   - **Deeper Technical Explanation:** Same principle as `refresh_tokens`: the raw token is only held briefly by the client/redirect, while the DB stores its irreversible hash and marks it consumed atomically.
   - **Implementation Area:** `github/app/`, `V16__create_github_app_foundation.sql`.
   - **Likely Follow-ups:** How does `V17` prevent two admins from racing the callback?

10. **A10. How does DevPulse handle cascading deletions involving external MinIO objects?**
    - **Concise Answer:** Deleting a project or attachment never blocks on MinIO HTTP calls inside the DB transaction; it records `storage_cleanup_tasks` (`V13`) transactionally and cleans MinIO asynchronously.
    - **Deeper Technical Explanation:** Prevents long-held DB locks if MinIO is slow, avoids partial deletes where MinIO succeeds but DB rolls back, and exposes `StorageCleanupHealthIndicator` + admin retry/orphan-scan endpoints.
    - **Implementation Area:** `issue/attachment/service/`, `StorageCleanupAdminController.java`.
    - **Likely Follow-ups:** What if an upload succeeds to MinIO, then the DB insert fails? (`PendingDeletionReconciler` / `StorageOrphanScanService`.)

11. **A11. How do you ensure `devpulse-backend` and `devpulse-analytics` never run in production with placeholder secrets?**
    - **Concise Answer:** `ProductionConfigValidator` (Java, `prod` profile) and `Settings.validate_production_config` (Python, `production` env) inspect secrets at startup and fail fast if placeholders or dev defaults are present.
    - **Deeper Technical Explanation:** Verified by `Phase17HardeningIntegrationTest` and `test_production_and_migration_config_reject_example_placeholders_without_leaking_secrets`, ensuring error messages never print secret values.
    - **Implementation Area:** `config/ProductionConfigValidator.java`, `devpulse-analytics/core/config.py`.
    - **Likely Follow-ups:** Why also check `validate_migration_config` separately in `analytics-migrate`?

12. **A12. Why did you pin GitHub Actions to commit SHAs and Docker images to `@sha256:` digests?**
    - **Concise Answer:** Mutable tags (`@v4`, `:latest`, `:17`) can be overwritten upstream in a supply-chain attack or break reproducibility; SHAs and multi-arch manifest-list digests are immutable.
    - **Deeper Technical Explanation:** `docs/CICD.md` documents the exact `git ls-remote` and `docker buildx imagetools inspect` verification process for updating pins.
    - **Implementation Area:** `.github/workflows/ci.yml`, `docker-compose.prod.yml`, `*/Dockerfile`, `docs/CICD.md`.
    - **Likely Follow-ups:** How do you keep pinned images updated for security patches?

13. **A13. How does `devpulse-analytics` avoid exposing workspace existence to unauthorized callers?**
    - **Concise Answer:** When `BACKEND_AUTH_VERIFY_URL` returns `403` or `404`, `BackendHttpWorkspaceAccessVerifier` raises `404 Workspace not found`, and missing projections also return `404`.
    - **Deeper Technical Explanation:** Prevents an attacker with a valid JWT from enumerating valid `workspaceId` UUIDs across tenants.
    - **Implementation Area:** `devpulse-analytics/core/security.py`, `tests/test_api.py`.
    - **Likely Follow-ups:** How do you distinguish a real `503` (backend unreachable) from `404`?

14. **A14. What happens if `devpulse-analytics` receives a malformed or unknown domain event?**
    - **Concise Answer:** Unknown event types are ignored safely and acked; invalid payloads raise `PayloadError`, retry up to `3` times, and route to `devpulse.analytics.dlq`.
    - **Deeper Technical Explanation:** Tested in `test_invalid_envelope_raises_payload_error` and `test_unsupported_event_type_is_ignored_safely`.
    - **Implementation Area:** `devpulse-analytics/events/processor.py`, `consumers/rabbitmq_consumer.py`.
    - **Likely Follow-ups:** How would you replay messages from `devpulse.analytics.dlq` after fixing a schema bug?

15. **A15. Explain the trade-off of `devpulse-frontend` invalidating React Query keys on WebSocket events vs. patching cache directly.**
    - **Concise Answer:** Targeted invalidation keeps REST endpoints as the single source of truth for DTO shapes, permissions, and pagination, at the cost of one lightweight HTTP GET per affected view.
    - **Deeper Technical Explanation:** Patching paginated, filtered issue lists directly from raw WebSocket events is notoriously bug-prone (sort order, filters, permission fields).
    - **Implementation Area:** `devpulse-frontend/src/features/realtime/lib/workspace-event-router.ts`.
    - **Likely Follow-ups:** How do you prevent a burst of 20 issue events from firing 20 analytics refetches? (`AnalyticsInvalidationScheduler`.)

16. **A16. How does `devpulse-backend` protect against slow-loris or oversized uploads?**
    - **Concise Answer:** Nginx enforces `client_max_body_size 15m` and read/send timeouts (`60s`), while `IssueAttachmentSection` validates 0-byte and `10 MB` limits client-side and Spring Boot enforces multipart limits server-side.
    - **Deeper Technical Explanation:** Rejecting invalid sizes at the edge and client saves backend JVM memory and S3 bandwidth.
    - **Implementation Area:** `nginx.conf`, `issue-attachments-section.tsx`, `AttachmentProperties.java`.
    - **Likely Follow-ups:** What if a user uploads an executable disguised as `.txt`?

17. **A17. How do you test database concurrency and advisory locks in CI without flaky mocks?**
    - **Concise Answer:** `ci.yml` runs real `postgres:17` and `rabbitmq:4` service containers and executes `test_pg_*` concurrency tests (advisory lock contention, in-flight TX before snapshot, multi-instance processing) against them.
    - **Deeper Technical Explanation:** In-memory SQLite (`aiosqlite`) runs unit tests fast locally, while PostgreSQL-specific concurrency tests are gated on `DEVPULSE_ANALYTICS_E2E_PG_URL` and run in CI.
    - **Implementation Area:** `devpulse-analytics/tests/test_postgres_concurrency_and_reconciliation.py`, `.github/workflows/ci.yml`.
    - **Likely Follow-ups:** Why did 17 analytics tests skip during local sandboxed runs?

18. **A18. How does `devpulse-backend` ensure graceful shutdown without dropping outbox or HTTP work?**
    - **Concise Answer:** `server.shutdown=graceful` with `GRACEFUL_SHUTDOWN_TIMEOUT=30s` stops accepting new requests while allowing active requests and DB transactions to finish.
    - **Deeper Technical Explanation:** Any background outbox or webhook task interrupted mid-flight is automatically recovered by stale-lock timeouts (`lockTimeoutSeconds=60`) on the next poll.
    - **Implementation Area:** `application.properties`, `OutboxPublisher.java`, `GitHubWebhookWorker.java`.
    - **Likely Follow-ups:** What happens if a graceful shutdown exceeds 30s?

19. **A19. How does DevPulse handle GitHub App suspension vs. deletion webhooks?**
    - **Concise Answer:** `installation` (`suspend`/`unsuspend`/`deleted`) and `installation_repositories` (`added`/`removed`) update `github_installations.status` and mark revoked `GITHUB_APP` repository connections inactive without deleting historical `github_issue_references` or touching `MANUAL` connections.
    - **Deeper Technical Explanation:** Preserving historical issue references keeps audit trails intact if an installation is later unsuspended.
    - **Implementation Area:** `github/service/GitHubWebhookWorker.java`, `GitHubAppLifecycleWebhookPostgresIntegrationTest.java`.
    - **Likely Follow-ups:** What limitation exists with `suspend`/`unsuspend` webhook ordering?

20. **A20. How would you evolve DevPulse to support multi-region active-active deployment?**
    - **Concise Answer:** Multi-region active-active would require replacing single-primary PostgreSQL + `SimpleBroker` + in-memory `GitHubInstallationTokenManager` with regional read replicas/CockroachDB or partitioned tenants, RabbitMQ STOMP relay/Redis, and distributed token caching.
    - **Deeper Technical Explanation:** DevPulse is intentionally optimized for single-region vertical + horizontal replica scaling with strong consistency—which is the right complexity budget for an engineering team platform.
    - **Implementation Area:** `docs/ARCHITECTURE.md`, `docker-compose.prod.yml`.
    - **Likely Follow-ups:** Where does tenant partitioning make multi-region easiest? (By `workspace_id`.)

---

### D. DevPulse-Specific Scenario Questions (15)

1. **S1. During Phase 17.5/17.6, `/analytics` returned `503` then `404` (`403` in analytics logs) then `404` (`column aggregate_sequence does not exist`). Walk through how you diagnosed and fixed each.**
   - **Concise Answer:** `503` was missing `devpulse-analytics/.env` (`JWT_SECRET`); `403` in `httpx` was inherited `HTTP_PROXY` intercepting `localhost:8080`; `ProgrammingError` was unapplied Alembic `0003_ordering_handoff`, fixed via `alembic upgrade head` + scoped rebuild.
   - **Deeper Technical Explanation:** Checking `/health` (`dead_lettered_count: 14`) and `uvicorn` logs pinpointed the exact root cause at each layer without guessing.
   - **Implementation Area:** `devpulse-analytics/.env`, `alembic/versions/0003_ordering_handoff.py`, `services/rebuild_service.py`.
   - **Likely Follow-ups:** How can we prevent proxy env vars from affecting internal service calls in code?

2. **S2. A workspace's sole `ADMIN` tries to demote themselves to `MEMBER` in Settings. What happens?**
   - **Concise Answer:** `WorkspaceService` blocks the mutation and returns `409 Conflict` (`"Cannot demote the final workspace admin"`), which the UI displays cleanly in the confirmation dialog.
   - **Deeper Technical Explanation:** Verified in Chrome E2E during Phase 17.5 (`qa.phase17.admin@devpulse.local`).
   - **Implementation Area:** `workspace/service/WorkspaceService.java`, `workspace-settings-page.tsx`.
   - **Likely Follow-ups:** How does `WorkspaceService` avoid a race if two admins demote each other simultaneously? (Row-level lock on workspace/members.)

3. **S3. Two tabs for the same user expire their JWT access tokens at the exact same millisecond. What happens?**
   - **Concise Answer:** Within one tab's JS runtime, `apiClient` and `analyticsClient` share a single-flight `refreshSession` promise; across separate tabs, the first refresh rotates the cookie and the second tab's stale cookie triggers re-auth or cookie sync.
   - **Deeper Technical Explanation:** Single-flight within the SPA prevents the 5-parallel-requests-per-page-load storm from tripping refresh-token reuse detection.
   - **Implementation Area:** `devpulse-frontend/src/api/client.ts`, `analyticsClient.ts`.
   - **Likely Follow-ups:** How would you coordinate refresh across multiple browser tabs? (`BroadcastChannel` / `navigator.locks`.)

4. **S4. A user deletes an issue with 3 MinIO attachments while MinIO is temporarily down. What happens?**
   - **Concise Answer:** The PostgreSQL transaction still commits the issue deletion and inserts 3 `storage_cleanup_tasks` rows; `StorageCleanupWorker` retries MinIO deletion asynchronously when MinIO recovers.
   - **Deeper Technical Explanation:** `StorageCleanupHealthIndicator` reflects degraded cleanup health without breaking user-facing issue deletion.
   - **Implementation Area:** `issue/attachment/service/StorageCleanupWorker.java`, `StorageCleanupHealthIndicator.java`.
   - **Likely Follow-ups:** How does `StorageCleanupRetentionJob` clean up completed tasks?

5. **S5. A project was created 3 days ago while `devpulse-analytics` was offline and its RabbitMQ queue wasn't bound yet. Now analytics shows `404`. How do you recover?**
   - **Concise Answer:** Ensure `alembic upgrade head` is current, then trigger a scoped rebuild via `POST /api/v1/analytics/admin/rebuilds` with `{"scope": "WORKSPACE", "workspace_id": "..."}` and `X-Analytics-Admin-Key`.
   - **Deeper Technical Explanation:** Verified in Phase 17.6 (`2` projects, `4` issues, `2` sprints rebuilt in ~150ms without affecting other workspaces).
   - **Implementation Area:** `devpulse-analytics/api/v1/operations.py`, `services/rebuild_service.py`.
   - **Likely Follow-ups:** Why is `ANALYTICS_ADMIN_API_KEY` separate from user JWTs?

6. **S6. A GitHub webhook delivery fails due to a transient error and hits `FAILED`. How does an admin retry it safely?**
   - **Concise Answer:** An `ADMIN` or `MAINTAINER` clicks **Retry delivery** in **Webhook Delivery Health**, calling `POST .../deliveries/{deliveryId}/retry`, which inserts an audited `github_webhook_retry_history` row and queues one controlled retry.
   - **Deeper Technical Explanation:** Partial unique index `V15` (`uq_github_webhook_retry_queued`) guarantees only one queued manual retry can exist per delivery at a time.
   - **Implementation Area:** `github/service/GitHubWebhookObservabilityService.java`, `V14`, `V15`.
   - **Likely Follow-ups:** Why allow manual retry even when `attempts >= workerMaxAttempts`?

7. **S7. A `MEMBER` user navigates directly to `/workspaces/:id/settings` in the browser. What do they see?**
   - **Concise Answer:** The page loads in read-only mode (`"Workspace details are read-only for your current role."`), hiding all Add Member, Role Select, Remove, and Delete Workspace controls, and backend endpoints enforce `403` on any direct API call.
   - **Deeper Technical Explanation:** Verified in Chrome E2E as `qa.phase17.member@devpulse.local`.
   - **Implementation Area:** `workspace-settings-page.tsx`, `WorkspaceAuthorizationService.java`.
   - **Likely Follow-ups:** Why enforce RBAC on both frontend and backend?

8. **S8. An issue is moved from `IN_PROGRESS` → `DONE` → `IN_PROGRESS` → `DONE` in the same sprint. How do Throughput and Cycle Time handle it?**
   - **Concise Answer:** Throughput deduplicates re-completed issues so it counts once in the period, and Cycle Time handles reopened transitions cleanly in `calculator.py`.
   - **Deeper Technical Explanation:** Both edge cases have dedicated unit tests in `test_analytics_calculations.py`.
   - **Implementation Area:** `devpulse-analytics/analytics/calculator.py`.
   - **Likely Follow-ups:** How does Burndown reflect an issue removed from a sprint mid-way?

9. **S9. Why does `GET /api/v1/workspaces/{id}/projects/{projectId}/github` return `404` when no repository is connected?**
   - **Concise Answer:** The repository connection resource does not exist yet for that project; the frontend treats `404` cleanly as `"No GitHub repository connected"` and renders the **Connect repository** CTA.
   - **Deeper Technical Explanation:** Observed in Chrome E2E on `QACORE` before connecting `qa-org/qa-core`.
   - **Implementation Area:** `github/controller/`, `devpulse-frontend/src/features/github/`.
   - **Likely Follow-ups:** Would returning `200` with `connected: false` or `204` be cleaner to avoid browser 404 console noise?

10. **S10. Someone tries to deploy `docker-compose.prod.yml` using `.env.prod.example` values unchanged. What happens?**
    - **Concise Answer:** Both `backend` (`ProductionConfigValidator`) and `analytics-migrate` / `analytics` (`Settings.validate_production_config`) reject `replace-with-*` placeholders and exit immediately without printing secrets.
    - **Deeper Technical Explanation:** `analytics` and `frontend` never even start because `depends_on` waits for `backend` (`service_healthy`) and `analytics-migrate` (`service_completed_successfully`).
    - **Implementation Area:** `ProductionConfigValidator.java`, `devpulse-analytics/core/config.py`, `docker-compose.prod.yml`.
    - **Likely Follow-ups:** Why shouldn't error messages include the offending secret value?

11. **S11. A developer pushes a PR with a new `V21` migration that breaks an Alembic assumption, or vice versa. How does CI catch it?**
    - **Concise Answer:** `migration-verification` runs clean-DB Flyway `migrate` + `validate` (`public`) and Alembic `upgrade head` (`analytics`) together, and `analytics-test` runs `pytest` against Flyway-migrated `public` + Alembic-migrated `analytics`.
    - **Deeper Technical Explanation:** Testing both schemas together in CI catches cross-schema contract drift before merge.
    - **Implementation Area:** `.github/workflows/ci.yml` (`migration-verification`, `analytics-test`).
    - **Likely Follow-ups:** Why does `migration-verification` verify `flyway_schema_history` and `analytics.alembic_version` separately?

12. **S12. In Phase 17.5, why was the Issue Attachments UI missing from `IssueDetailDialog` even though MinIO and `IssueAttachmentController` worked?**
    - **Concise Answer:** The backend API, MinIO cleanup, frontend activity labels (`ATTACHMENT_ADDED`/`DELETED`), and WebSocket router were built, but the `IssueAttachmentsSection` component and API client hadn't been wired into `IssueDetailDialog` yet—caught by real E2E browser testing.
    - **Deeper Technical Explanation:** Implementing `issue-attachment-api.ts`, `use-issue-attachments.ts`, and `IssueAttachmentsSection` closed the gap cleanly.
    - **Implementation Area:** `devpulse-frontend/src/features/issues/`.
    - **Likely Follow-ups:** What client-side validations did you add to `IssueAttachmentsSection`?

13. **S13. Why does `devpulse-backend` have `KanbanBoardController` if there is no `/kanban` route in `devpulse-frontend`?**
    - **Concise Answer:** Backend board endpoints were implemented early, while the frontend prioritizes the searchable/filterable Issues view and Sprints view; we document this transparently as partial/planned rather than hiding it.
    - **Deeper Technical Explanation:** Listed explicitly in `README.md` under "Partial / Planned".
    - **Implementation Area:** `kanban/`, `README.md`.
    - **Likely Follow-ups:** What would it take to add the Kanban board route in `devpulse-frontend`?

14. **S14. A user uploads a 0-byte file or a 15 MB file in `IssueAttachmentsSection`. What happens?**
    - **Concise Answer:** `IssueAttachmentsSection` rejects 0-byte files (`"Cannot upload an empty file."`) and >10 MB files (`"File exceeds the 10 MB attachment size limit."`) immediately in `role="alert"` before any network request, and Nginx also enforces `client_max_body_size 15m`.
    - **Deeper Technical Explanation:** Verified in `issue-attachments-section.test.tsx`.
    - **Implementation Area:** `issue-attachments-section.tsx`, `nginx.conf`.
    - **Likely Follow-ups:** How does `IssueAttachmentController` handle multipart errors from Spring?

15. **S15. Two `devpulse-analytics` instances consume from `devpulse.analytics.queue` concurrently. How do they avoid corrupting projections?**
    - **Concise Answer:** RabbitMQ distributes messages across consumers, `devpulse-analytics` processes independent aggregates concurrently while serializing/locking per-aggregate updates and enforcing `(aggregate_sequence, occurred_at)` + `processed_events` idempotency in PostgreSQL.
    - **Deeper Technical Explanation:** Verified in `test_pg_rabbitmq_multiple_analytics_instances_process_independent_aggregates_concurrently`.
    - **Implementation Area:** `devpulse-analytics/repositories/event_repository.py`, `events/processor.py`.
    - **Likely Follow-ups:** What happens if two messages for the *same* aggregate are delivered to two workers at the same time?

---

## 8. Engineering Trade-offs

| Decision | Alternative Considered | Benefits Chosen | Disadvantages / Limitations |
| --- | --- | --- | --- |
| **Spring Boot Modular Monolith + FastAPI Analytics** | Full microservices for every domain, or doing analytics inside Java | ACID transactions across workspaces/issues/sprints/outbox without distributed 2PC; decoupled analytical projections in Python | Single-deployable backend scales as one unit; analytics is eventually consistent |
| **Shared PostgreSQL DB (`public` + `analytics` schemas)** | Separate physical PostgreSQL servers | Enables Phase 16.22 advisory-lock coordination (`pg_advisory_lock`) during rebuilds and outbox retention without distributed locks | Requires discipline so `devpulse-backend` and `devpulse-analytics` respect schema boundaries and connection pool budgets |
| **PostgreSQL Transactional Outbox (`FOR UPDATE SKIP LOCKED` polling)** | Direct RabbitMQ publish in `@Transactional` or Debezium CDC | Eliminates dual-write drift without adding Kafka/Debezium operational complexity | Polling introduces minor latency (`pollIntervalMs=2000`) and DB polling load at very high throughput |
| **PostgreSQL `rate_limit_buckets` (`V20`)** | Redis fixed/sliding window | Zero extra infrastructure dependency; coordinates across backend replicas atomically | Fixed-window boundary bursts; higher write load on PostgreSQL under extreme traffic |
| **In-memory `SimpleBroker` STOMP + targeted React Query invalidation** | RabbitMQ STOMP relay + patching React Query cache directly from WS payloads | Simple deployment; REST remains authoritative for DTOs, pagination, and RBAC | Single-node STOMP broker does not fan out across multiple backend replicas without switching to `enableStompBrokerRelay` |
| **In-memory JWT + HTTP-only Refresh Cookie** | Storing JWT in `localStorage` | Protects access tokens from XSS `localStorage` reads; single-flight refresh prevents rotation storms | Requires `CookieCsrfOriginFilter` (`Origin`/`Referer` check) and `AUTH_COOKIE_SECURE=true` over HTTPS in prod |
| **GitHub App Installation + Manual Fallback (`GITHUB_APP_ENABLED`)** | User OAuth tokens only | Installation tokens survive user offboarding and scope cleanly per workspace (`V17` partial unique index) | Historical commit/PR backfill is not implemented; manual mode stores metadata without GitHub API verification; `suspend`/`unsuspend` webhooks follow arrival order |
| **Backend `KanbanBoardController` without frontend `/kanban` route** | Shipping an incomplete board UI | Kept frontend focused on high-quality searchable Issues and Sprints workflows | Backend Kanban endpoints are currently unexposed in the React router |

---

## 9. Honest Interview Preparation

Being transparent about scope, verification status, and limitations is a hallmark of senior engineering maturity. Use this exact breakdown:

1. **Implemented & Browser-Verified (Phase 17.5 / 17.6 Chrome E2E):**
   - Authentication (`/login`, `/register`, refresh persistence, logout, protected route guards).
   - Multi-tenant Workspaces & RBAC (`ADMIN`, `MAINTAINER`, `MEMBER`, final-admin `409` protection, read-only `MEMBER` enforcement).
   - Projects (`PLANNED` → `ACTIVE`), Issues (`BACKLOG` → `DONE`, priority/description edits, search/filter), Comments (create/edit), and Activity timeline.
   - Sprints (`Plan sprint`, assign issues, `Start`, `Complete`), real-time Topbar Bell updates & `/notifications` (`Mark all as read`).
   - Analytics Dashboard (all 6 metrics returning `200 OK` with live data on `QALIVE` and `QACORE` after Alembic `0003` + scoped rebuild).
   - Manual GitHub repository connection, validation, disconnect, and Webhook Delivery Health UI.
   - Responsive layouts across Desktop (`1440×900`), Tablet (`768×1024`), and Mobile (`375×812`).

2. **Implemented, UI-Rendered & Unit-Tested, but Not Fully Browser-Verified:**
   - **Issue Attachments Upload/Download/Delete:** Backend `IssueAttachmentController` + MinIO + `storage_cleanup_tasks` are implemented and `UP`, `IssueAttachmentsSection` renders `200 OK` (`GET .../attachments`) in Chrome, and `issue-attachments-section.test.tsx` verifies validation/upload/delete in Vitest. However, automated Chrome MCP `upload_file` was blocked by MCP workspace-root policy, so a manual browser file-picker sanity check is still recommended.

3. **Awaiting Remote CI Verification:**
   - `.github/workflows/ci.yml` (all 6 parallel jobs including full `@SpringBootTest` suite, Postgres-backed analytics concurrency tests, clean-DB Flyway+Alembic verification, Docker Buildx, and Trivy/Gitleaks/`npm audit`/`pip-audit`) is authored and locally unit-tested (`45` backend unit tests, `6` frontend Vitest tests, `38` analytics unit tests), but remote GitHub Actions execution has not been triggered yet.

4. **Not Demonstrated / Out of Scope in Local Demo:**
   - **GitHub App OAuth & Live Webhooks:** Tested in `GITHUB_APP_ENABLED=false` manual mode; live GitHub App installation and inbound webhook delivery require GitHub App credentials and a public webhook tunnel.
   - **Kanban Board UI & GitHub Historical Backfill:** Documented transparently as partial/planned in `README.md`.

### How to Frame Limitations Confidently in an Interview
> *"I intentionally prioritized end-to-end reliability on the core flows—auth, RBAC, outbox, WebSockets, and analytics—over rushing half-baked extras. For example, GitHub App OAuth and webhook workers are implemented and integration-tested in Java, while the local demo uses manual repository metadata because there's no public webhook tunnel. Similarly, I verified the attachments UI rendering and Vitest coverage, and flagged manual browser file-picker verification and remote CI execution as the remaining pre-release gates."*

---

## 10. Mock Interview (30 Questions — Increasing Difficulty)

### Round 1: Warm-Up & Core Concepts (Q1–Q10)

1. **Q1. Give me a 30-second overview of DevPulse.**
   - *Evaluation Criteria:* Clear problem statement, 3-service architecture, key technologies.
   - *Strong Answer Example:* "DevPulse is a multi-tenant engineering collaboration and analytics platform built with Spring Boot 4.2, React 19, and FastAPI. It unifies workspaces, RBAC, issues, sprints, MinIO attachments, STOMP real-time sync, and event-driven delivery metrics via PostgreSQL and RabbitMQ."

2. **Q2. How are workspaces isolated in DevPulse?**
   - *Evaluation Criteria:* Mentions `workspace_id` scoping and server-side RBAC enforcement.
   - *Strong Answer Example:* "Every workspace-scoped entity carries `workspace_id`, and every backend service calls `WorkspaceAuthorizationService` (`requireMembership`, `requireMaintainerOrAdmin`, `requireAdmin`) using the authenticated JWT subject before reading or mutating data."

3. **Q3. What roles exist and how is the last admin protected?**
   - *Evaluation Criteria:* `ADMIN`, `MAINTAINER`, `MEMBER`; `409 Conflict` final-admin protection.
   - *Strong Answer Example:* "`ADMIN` manages members and workspace lifecycle, `MAINTAINER` manages projects/sprints/GitHub, and `MEMBER` works on issues/comments. Demoting or removing the sole `ADMIN` throws a `409 Conflict` so a workspace can never be orphaned."

4. **Q4. Where does the frontend store JWT access tokens and why?**
   - *Evaluation Criteria:* In memory (not `localStorage`), paired with HTTP-only refresh cookie.
   - *Strong Answer Example:* "Access tokens stay strictly in JavaScript memory to protect against XSS token theft from `localStorage`, while an HTTP-only `SameSite=Lax` refresh cookie lets `POST /api/v1/auth/refresh` restore sessions on page reload."

5. **Q5. Why does `devpulse-backend` use Flyway with `ddl-auto=validate`?**
   - *Evaluation Criteria:* Deterministic versioned SQL migrations (`V1`–`V20`) and drift detection.
   - *Strong Answer Example:* "Flyway owns all `public` schema changes (`V1`–`V20`), and `ddl-auto=validate` ensures Hibernate fails fast at startup if any JPA entity doesn't match the migrated schema."

6. **Q6. Why are issue attachments stored in MinIO instead of PostgreSQL?**
   - *Evaluation Criteria:* Keeps binary blobs out of OLTP tables/WAL; DB holds metadata only.
   - *Strong Answer Example:* "PostgreSQL stores only metadata and SHA-256 checksums in `issue_attachments`, while MinIO stores the binary objects via the AWS S3 SDK so database backups and buffers stay lean."

7. **Q7. What six metrics does `devpulse-analytics` provide?**
   - *Evaluation Criteria:* Names all 6 accurately.
   - *Strong Answer Example:* "Sprint Velocity, Sprint Burndown, Throughput, Cycle Time, Team Workload, and Bottlenecks."

8. **Q8. What happens in the UI if `devpulse-analytics` is down?**
   - *Evaluation Criteria:* Non-fatal isolation per metric card with retry; core workflows unaffected.
   - *Strong Answer Example:* "Each analytics card handles errors independently with a Retry button, so an analytics outage never blocks issue tracking, sprints, or comments."

9. **Q9. How does `devpulse-frontend` keep React Query caches fresh in real time?**
   - *Evaluation Criteria:* STOMP `/ws` → `EventDeduplicator` → `routeWorkspaceEvent` → targeted invalidation.
   - *Strong Answer Example:* "`WebSocketManager` subscribes to `/topic/workspaces/{workspaceId}/events`, deduplicates by `eventId`, and `routeWorkspaceEvent` invalidates only the affected React Query keys so REST remains authoritative."

10. **Q10. What is the difference between `issue_comments` and `issue_activities`?**
    - *Evaluation Criteria:* Mutable user comments vs. immutable chronological audit log.
    - *Strong Answer Example:* "`issue_comments` supports creating, editing, and deleting user comments, while `issue_activities` is an immutable timeline recording creation, status/priority changes, comments, attachments, and GitHub links."

### Round 2: Implementation & Concurrency (Q11–Q20)

11. **Q11. How do you prevent a `401` refresh storm when a page loads 5 parallel API calls with an expired access token?**
    - *Evaluation Criteria:* Single-flight `refreshSession` promise + session-epoch guard.
    - *Strong Answer Example:* "`apiClient` and `analyticsClient` share a single-flight `refreshSession` promise; all 5 `401`s await that one `POST /api/v1/auth/refresh` call, and a session-epoch check discards stale refreshes if the user logs out mid-flight."

12. **Q12. How does `CookieCsrfOriginFilter` mitigate CSRF on refresh/logout?**
    - *Evaluation Criteria:* `Origin`/`Referer` allowlist check on `POST /api/v1/auth/refresh` and `/logout`.
    - *Strong Answer Example:* "Because those two endpoints rely on an HTTP-only cookie, `CookieCsrfOriginFilter` runs before `BearerTokenAuthenticationFilter` and rejects requests whose `Origin` or `Referer` doesn't match `CORS_ALLOWED_ORIGINS`."

13. **Q13. Why does `devpulse-backend` use a transactional outbox instead of publishing to RabbitMQ inside `@Transactional`?**
    - *Evaluation Criteria:* Eliminates dual-write drift between PostgreSQL commit and broker publish.
    - *Strong Answer Example:* "RabbitMQ doesn't participate in PostgreSQL's transaction. Writing to `outbox_events` in the same DB transaction guarantees atomicity; `OutboxPublisher` then relays events with publisher confirms (`correlated`, `mandatory=true`) and exponential backoff."

14. **Q14. How do `OutboxPublisher` and `GitHubWebhookWorker` avoid duplicate processing across multiple replicas?**
    - *Evaluation Criteria:* `FOR UPDATE SKIP LOCKED`, `claim_token` fencing, stale-lock recovery.
    - *Strong Answer Example:* "Workers claim rows with `FOR UPDATE SKIP LOCKED` and stamp a unique `claim_token` UUID. Completion updates fence on `claim_token`, so even if a slow worker wakes up after lock timeout, it cannot overwrite a reclaimed row."

15. **Q15. How are `storage_cleanup_tasks` used when deleting an attachment or project?**
    - *Evaluation Criteria:* Async MinIO cleanup queued transactionally (`V13`) + reconciler/orphan scan.
    - *Strong Answer Example:* "Deletion commits metadata removal and a `storage_cleanup_tasks` row in one transaction; `StorageCleanupWorker` and `PendingDeletionReconciler` delete MinIO objects asynchronously so S3 latency or outages never break DB transactions."

16. **Q16. How does `PostgresRateLimiterService` enforce rate limits without Redis?**
    - *Evaluation Criteria:* Atomic `INSERT ... ON CONFLICT DO UPDATE RETURNING request_count` on `rate_limit_buckets` (`V20`).
    - *Strong Answer Example:* "Each request increments `(bucket_key, window_start)` atomically in PostgreSQL using `ON CONFLICT DO UPDATE`, giving replica-safe fixed-window rate limiting without adding Redis."

17. **Q17. How are GitHub webhooks authenticated and deduplicated?**
    - *Evaluation Criteria:* Raw-body HMAC-SHA256 `MessageDigest.isEqual` + delivery ID deduplication.
    - *Strong Answer Example:* "`GitHubSignatureVerifier` computes HMAC-SHA256 over raw request bytes before JSON parsing using constant-time `MessageDigest.isEqual`, and `github_webhook_deliveries` deduplicates by delivery ID."

18. **Q18. How does `V17` prevent two concurrent GitHub App callbacks from linking two installations to one workspace?**
    - *Evaluation Criteria:* PostgreSQL partial unique index `WHERE status <> 'DELETED'`.
    - *Strong Answer Example:* "Migration `V17` creates a partial unique index on `github_installations(workspace_id) WHERE status <> 'DELETED'`, enforcing the invariant at the database level while keeping historical deleted installations."

19. **Q19. How does `devpulse-analytics` verify workspace access without duplicating `workspace_members`?**
    - *Evaluation Criteria:* Local `HS256` JWT validation + `BACKEND_AUTH_VERIFY_URL` check + `404` non-enumeration.
    - *Strong Answer Example:* "It validates the JWT signature and issuer locally, then calls `GET /api/v1/workspaces/{workspaceId}` on `devpulse-backend` with the user's Bearer token, mapping `403`/`404` to `404` to prevent workspace enumeration."

20. **Q20. How does `devpulse-analytics` prevent Flyway and Alembic from colliding in the same PostgreSQL database?**
    - *Evaluation Criteria:* Separate schemas (`public` vs `analytics`) and separate migration tables (`flyway_schema_history` vs `analytics.alembic_version`).
    - *Strong Answer Example:* "Flyway exclusively manages `public`, while Alembic configures `DATABASE_SCHEMA=analytics` and runs in a dedicated one-shot `analytics-migrate` container before `analytics` starts."

### Round 3: Deep System Design, Debugging & Trade-offs (Q21–Q30)

21. **Q21. Two events for the same issue arrive at `devpulse-analytics` out of order with identical `occurred_at` timestamps. What happens?**
    - *Evaluation Criteria:* `aggregate_sequence` (`V19`) + `processed_events` idempotency.
    - *Strong Answer Example:* "Each outbox event carries a monotonic `aggregate_sequence` per `(aggregate_type, aggregate_id)`. `events/processor.py` compares `(aggregate_sequence, occurred_at)` so lower-sequence stale events never overwrite newer state, even with identical timestamps."

22. **Q22. Walk through how an analytics rebuild avoids losing live RabbitMQ events that arrive during the rebuild.**
    - *Evaluation Criteria:* Snapshot watermark, staging tables, PostgreSQL advisory lock, handoff position.
    - *Strong Answer Example:* "`rebuild_service.py` records the primary `outbox_events` watermark, loads data into staging tables in batches, acquires a PostgreSQL advisory lock for cutover, and preserves the handoff position so post-snapshot events apply cleanly without pre-snapshot stragglers overwriting them."

23. **Q23. In Phase 17.6, `devpulse-analytics` returned `404` and its logs showed `GET http://localhost:8080/... -> 403`. What caused it and how did you prove it?**
    - *Evaluation Criteria:* Inherited `HTTP_PROXY` routing `localhost:8080` through local proxy.
    - *Strong Answer Example:* "`httpx.AsyncClient` honored `HTTP_PROXY` from the shell, sending internal `:8080` calls to the sandbox proxy which returned `403`. Restarting `uvicorn` with `HTTP_PROXY`/`HTTPS_PROXY` unset immediately resolved it."

24. **Q24. How would you scale DevPulse's WebSocket layer if `devpulse-backend` runs 4 replicas behind a load balancer?**
    - *Evaluation Criteria:* Identifies `SimpleBroker` limitation and RabbitMQ STOMP relay solution.
    - *Strong Answer Example:* "Currently `SimpleBroker` is in-memory per backend instance, so a client connected to replica A wouldn't see broadcasts from replica B. Replacing it with `enableStompBrokerRelay` backed by RabbitMQ's STOMP plugin fans out across all replicas."

25. **Q25. How does `ProductionConfigValidator` protect production deployments?**
    - *Evaluation Criteria:* Fail-fast startup check for missing/placeholder secrets without leaking them.
    - *Strong Answer Example:* "Under the `prod` profile, `ProductionConfigValidator` rejects `replace-with-`, `change-me`, or dev fallback secrets and aborts startup before serving traffic, without printing the secret values in logs."

26. **Q26. Explain how `.github/workflows/ci.yml` achieves supply-chain security.**
    - *Evaluation Criteria:* 40-char SHA action pins, `@sha256:` image digests, binary checksums, Gitleaks/Trivy/`npm audit`/`pip-audit`.
    - *Strong Answer Example:* "All actions are pinned to 40-character commit SHAs, all base/service images use verified multi-arch `@sha256:` digests, `actionlint` and `gitleaks` tarballs are SHA256-verified, and Trivy + `npm audit` + `pip-audit` gate `HIGH`/`CRITICAL` vulnerabilities."

27. **Q27. Why does `nginx.conf` return `404` for `/actuator`, `/metrics`, and `/analytics/metrics`?**
    - *Evaluation Criteria:* Internal observability endpoints must not be exposed on the public ingress.
    - *Strong Answer Example:* "Health probes and Prometheus metrics are for internal orchestrator/monitoring scraping on the `devpulse_internal` network; blocking them at Nginx prevents leaking topology, JVM, and business metrics publicly."

28. **Q28. What happens if `OutboxRetentionJob` runs while an analytics rebuild is in progress?**
    - *Evaluation Criteria:* `minimumRetentionHours` (`24h`) + shared-DB advisory-lock coordination (`Phase 16.22`).
    - *Strong Answer Example:* "Outbox retention enforces at least 24h retention and coordinates via shared-DB advisory locks so an active rebuild's watermark and in-flight events aren't pruned mid-handoff."

29. **Q29. What are the honest current limitations of DevPulse before production release?**
    - *Evaluation Criteria:* Candid, accurate assessment matching Phase 17.6 findings.
    - *Strong Answer Example:* "Three specific items: remote GitHub Actions CI hasn't been triggered yet, attachment upload/download/delete needs a manual browser file-picker sanity check (due to Chrome MCP workspace-root limits), and GitHub App OAuth/historical backfill aren't demonstrated locally."

30. **Q30. If you had one more sprint on DevPulse, what single architectural improvement would you prioritize and why?**
    - *Evaluation Criteria:* Thoughtful prioritization tied to real codebase trade-offs.
    - *Strong Answer Example:* "Either wiring RabbitMQ's STOMP relay (`enableStompBrokerRelay`) so WebSockets scale horizontally across backend replicas, or setting `trust_env=False` on internal `httpx` calls in `devpulse-analytics` plus exposing the backend `KanbanBoardController` in the React frontend."
