# How to Present DevPulse in an Interview or Project Evaluation

## 30-Second Elevator Pitch
> "DevPulse is a full-stack, multi-tenant engineering project management and analytics platform built with React 19, Spring Boot, and FastAPI. It combines workspace RBAC, issue and sprint tracking, MinIO file attachments, real-time STOMP WebSocket sync, and an event-driven analytics pipeline powered by a PostgreSQL transactional outbox and RabbitMQ."

## 2-Minute Project Explanation
- **Problem:** Engineering teams often split work across separate issue trackers, sprint boards, file storage, and analytics dashboards, making real-time visibility and consistent metrics hard to maintain.
- **Solution:** DevPulse unifies workspace/project management, issues, sprints, comments, attachments, notifications, and project analytics in one platform.
- **Architecture:** A Spring Boot backend (`:8080`) acts as the transactional source of truth in PostgreSQL (`public` schema), publishing domain events via a transactional outbox to RabbitMQ. A separate Python FastAPI service (`:8000`) consumes those events into an isolated `analytics` schema to compute Velocity, Burndown, Throughput, Cycle Time, Workload, and Bottlenecks. A React 19 + TypeScript + TanStack Query frontend (`:5173`) subscribes to STOMP WebSocket topics for targeted cache invalidation.

## 5-Minute Technical Walkthrough
1. **Auth & Security:** Short-lived JWT access tokens kept in memory + rotating HTTP-only refresh cookies (`POST /api/v1/auth/refresh`), with single-flight refresh concurrency in `apiClient` and backend RBAC (`ADMIN`, `MAINTAINER`, `MEMBER`).
2. **Transactional Outbox → RabbitMQ:** Business mutations and `outbox_events` rows commit in the same PostgreSQL transaction, eliminating dual-write inconsistencies.
3. **Three Consumers:** `devpulse.notifications.queue` (notifications), `devpulse.domain.events.queue` (STOMP fanout), and `devpulse.analytics.queue` (FastAPI projections).
4. **Real-Time Frontend Sync:** `WebSocketManager` + `EventDeduplicator` + `routeWorkspaceEvent` invalidate only affected React Query keys rather than mutating cache directly from WebSocket payloads.
5. **Durable Background Workers:** Both the GitHub webhook worker (`FOR UPDATE SKIP LOCKED` + `claim_token`) and MinIO `storage_cleanup_tasks` worker handle crashes, retries, and stale locks safely.

## Genuine Engineering Challenges & Solutions

| Challenge | Solution Verified in Codebase |
| --- | --- |
| **Concurrent 401 refresh storms** | `src/api/client.ts` and `src/api/analyticsClient.ts` share a single-flight `refreshSession` promise and session-epoch guard so multiple 401s trigger only one refresh. |
| **Dual-write drift between DB and RabbitMQ** | `OutboxEventService` writes events into `outbox_events` in the same DB transaction as the domain mutation; a scheduled relay publishes with lock recovery. |
| **Duplicate or out-of-order WebSocket events** | `EventDeduplicator` tracks seen `eventId`s, `WorkspaceRoutingResolver` resolves owning `workspaceId` from DB relationships, and `routeWorkspaceEvent` triggers REST refetches. |
| **Webhook worker crash & duplicate processing** | `GitHubWebhookWorker` claims rows with `FOR UPDATE SKIP LOCKED`, assigns a per-claim `claim_token` UUID, and commits business changes + `PROCESSED` status atomically. |
| **Orphaned S3/MinIO objects on deletion** | Attachment/project deletion records `storage_cleanup_tasks` (`V13`) inside the transaction and cleans MinIO objects asynchronously. |

## Potential Interview Questions & Answer Guidance

- **System Architecture:** *Why use a separate Python analytics service instead of querying the Java database directly?* — Decouples analytical read projections (`analytics` schema) from OLTP tables, demonstrates polyglot event-driven integration over RabbitMQ, and keeps heavy metric calculations isolated.
- **Messaging & Consistency:** *How do you prevent losing events if RabbitMQ is temporarily down?* — The transactional outbox persists events in PostgreSQL first and retries publishing with exponential backoff.
- **Database:** *How do you keep Flyway and Alembic from conflicting?* — Flyway owns the `public` schema; Alembic owns the separate `analytics` schema (`DATABASE_SCHEMA=analytics`).
- **Security:** *How are GitHub webhooks authenticated?* — `GitHubSignatureVerifier` verifies `X-Hub-Signature-256` over raw request bytes using constant-time `MessageDigest.isEqual` before JSON parsing.
- **GitHub Integration Trade-offs:**
  - *Why GitHub App installation authorization over OAuth user-to-server?* GitHub App installation tokens are scoped to the workspace's authorized installation and selected repositories rather than a single user's personal OAuth permissions, surviving individual user offboarding while supporting fine-grained repository permissions and RS256 App JWT verification.
  - *Installation Token Caching:* `GitHubInstallationTokenManager` caches installation access tokens in memory (bounded, with striped locks) and refreshes proactively inside a configurable safety buffer (`GITHUB_APP_TOKEN_REFRESH_BUFFER_SECONDS`, default `300s`) without persisting tokens to PostgreSQL.
  - *One Non-Deleted Installation per Workspace (`V17`):* Enforced via a PostgreSQL partial unique index (`uq_github_installations_workspace_non_deleted` on `workspace_id WHERE status <> 'DELETED'`) so concurrent callbacks cannot attach two active installations to the same workspace.
  - *Durable Webhook Processing & Controlled Retry:* Webhooks are verified with raw-body HMAC-SHA256, deduplicated by delivery ID, claimed with `FOR UPDATE SKIP LOCKED` + `claim_token` fencing, and audited in `github_webhook_retry_history` (`V14`/`V15` unique queued retry index). Manual retries allow one controlled attempt even after `attempts >= workerMaxAttempts`.
  - *Genuine Limitations:* Manual repository connection remains available as a fallback (`GITHUB_MANUAL_CONNECTION_ENABLED=true`) without GitHub API verification; historical commit/PR backfill sync is planned rather than implemented; suspend/unsuspend lifecycle webhooks follow arrival order because GitHub payloads do not provide a monotonic sequence number.
- **Trade-offs & Limitations:** *What are the current limitations?* — Analytics is eventually consistent; Kanban board endpoints exist in backend (`KanbanBoardController`) without a frontend board route yet; GitHub historical commit/PR backfill is not yet implemented, and manual repository connections remain unverified against GitHub APIs when used.
