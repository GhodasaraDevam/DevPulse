# DevPulse — Recruiter Demo Guide

A practical, verified **5–7 minute** demonstration script and pre-demo runbook for DevPulse, aligned with the Phase 17.6 E2E verification pass.

> **Security note:** Never expose real credentials, JWT secrets, or production `.env` values during a live demo. Use the dedicated local QA accounts and workspace below.

---

## 1. Pre-Demo Launch Checklist

### Local Infrastructure & Services
1. **Start infrastructure** (`docker compose up -d` from repository root):
   - **PostgreSQL 17** on `:5433` (`devpulse` database: `public` and `analytics` schemas)
   - **RabbitMQ 4** on `:5672` (management UI on `:15672`)
   - **MinIO** on `:9000` (console on `:9001`, bucket `devpulse-attachments`)
2. **Verify database migrations:**
   - **Backend (`public` schema):** Flyway `V1`–`V20` applied automatically by `devpulse-backend` on startup.
   - **Analytics (`analytics` schema):** Confirm Alembic is at head (`0003_ordering_handoff`):
     ```bash
     cd /Users/Devam/DevPulse/devpulse-analytics
     .venv/bin/alembic upgrade head
     ```
3. **Start `devpulse-backend` (`:8080`, `dev` profile)** and **`devpulse-frontend` (`:5173`)**.
4. **Start `devpulse-analytics` (`:8000`) cleanly without proxy variables** (so internal `httpx` calls to `BACKEND_AUTH_VERIFY_URL=http://localhost:8080/api/v1/workspaces` are not intercepted by shell proxy settings):
   ```bash
   cd /Users/Devam/DevPulse/devpulse-analytics
   unset HTTP_PROXY HTTPS_PROXY http_proxy https_proxy
   .venv/bin/uvicorn main:app --host 0.0.0.0 --port 8000
   ```
5. **Verify health endpoints** before opening the browser:
   - `http://localhost:8080/actuator/health` → `{"status":"UP"}` (PostgreSQL, MinIO, RabbitMQ, readiness, liveness, `storageCleanup` all `UP`)
   - `http://localhost:8000/health` → `{"status":"ok"}` (`database: "up"`, `rabbitmq.connected: true`, `consumer.consuming: true`)

### Verified QA Data Ready for Demo
- **QA Accounts:**
  - Admin: `qa.phase17.admin@devpulse.local`
  - Member: `qa.phase17.member@devpulse.local`
- **Workspace:** `QA Phase17 Workspace` (`qa-phase17-workspace`)
- **Projects:** `QA Live Analytics` (`QALIVE`, `ACTIVE`) and `QA Core` (`QACORE`, `ACTIVE`)
- **Sprints:** `QA Live Sprint` (`ACTIVE`) and `QA Sprint 1` (`COMPLETED`)

---

## 2. 5–7 Minute Recruiter Demo Walkthrough

### Segment 1 — Introduction (30 seconds)
- **Where:** `/login` (or `/workspaces` if already signed in).
- **Script:**
  > *"DevPulse is a full-stack engineering collaboration platform designed to help teams manage workspaces, projects, issues, sprints, and engineering analytics in one place."*
- **Key point:** Briefly note that authentication uses short-lived in-memory JWT access tokens paired with HTTP-only rotating refresh cookies and single-flight `401` token refresh.

### Segment 2 — Workspace Management & RBAC (45 seconds)
- **Where:** `/workspaces` → **New workspace** → `/workspaces/:workspaceId/overview` → `/workspaces/:workspaceId/settings`.
- **Actions:**
  1. Show `QA Phase17 Workspace` (or click **New workspace** to show the creation dialog).
  2. Open **Workspace Settings** (`/workspaces/:workspaceId/settings`) to show members and role badges (`ADMIN`, `MAINTAINER`, `MEMBER`).
- **Talking points:**
  - Multi-tenant workspace isolation is enforced on every backend endpoint.
  - `ADMIN` manages members, roles, and workspace deletion (including final-admin protection returning `409 Conflict`).
  - `MAINTAINER` manages projects, sprints, and repository connections.
  - `MEMBER` has read-only access to workspace settings, projects, and sprints while participating in issues and comments.

### Segment 3 — Project & Issue Management (90 seconds)
- **Where:** `/workspaces/:workspaceId/projects` → `/workspaces/:workspaceId/issues`.
- **Actions:**
  1. Open `/workspaces/:workspaceId/projects` (note `QA Live Analytics (QALIVE)` and `QA Core (QACORE)`; new projects start in `PLANNED` status and transition to `ACTIVE`).
  2. Open `/workspaces/:workspaceId/issues` and click **New issue** (new issues start in `BACKLOG` status).
  3. Open an issue detail modal (e.g., `QALIVE-1` or the newly created issue):
     - Change **Priority** (e.g., `HIGH` → `MEDIUM`) and transition **Status** via **Update status** (`BACKLOG` → `TODO` → `IN_PROGRESS` → `IN_REVIEW` → `DONE`).
     - Scroll to **Comments** and post a comment.
     - Scroll to **Activity** to show the chronological audit trail (`Issue created`, `Priority changed`, `Status changed`, `Comment added`).
     - Point out the **Attachments** section (backed by MinIO and asynchronous `storage_cleanup_tasks` on deletion).

### Segment 4 — Sprint Management (45 seconds)
- **Where:** `/workspaces/:workspaceId/sprints`.
- **Actions:**
  1. Show `QA Live Sprint` (`ACTIVE`) and `QA Sprint 1` (`COMPLETED`), or click **Plan sprint** to show sprint creation with date validation.
  2. Show assigning a backlog issue to a sprint, starting (**Start**), and completing (**Complete**) a sprint.
- **Talking point:** Sprint lifecycle transitions and issue status changes emit domain events via the transactional outbox, feeding Sprint Velocity and Sprint Burndown projections asynchronously.

### Segment 5 — Real-Time Notifications (30 seconds)
- **Where:** Topbar notification bell → `/notifications`.
- **Actions:**
  1. Point out the topbar bell unread count updating live after workspace/sprint events without a page refresh.
  2. Open the bell popover or `/notifications` and click **Mark all as read**.
- **Talking point:** Backend outbox events flow through RabbitMQ to `DomainEventWebSocketBridge` and `NotificationConsumer`, pushing STOMP `/ws` topic updates (`/topic/workspaces/{workspaceId}/events` and `/user/queue/notifications`) for targeted React Query cache invalidation.

### Segment 6 — Engineering Analytics (60 seconds)
- **Where:** `/workspaces/:workspaceId/analytics`.
- **Actions:**
  1. Select `QA Live Analytics (QALIVE)` (or `QA Core (QACORE)`).
  2. Walk through all six dashboard sections:
     - **Sprint Velocity**
     - **Sprint Burndown** (switch sprint selector to `QA Live Sprint`)
     - **Throughput**
     - **Cycle Time**
     - **Team Workload**
     - **Bottlenecks** (adjust hour threshold filter)
- **Talking point:** Analytics is powered by a separate Python FastAPI service (`devpulse-analytics`) consuming asynchronous RabbitMQ domain events into an isolated `analytics` PostgreSQL schema so analytical queries never contend with OLTP writes.

### Segment 7 — GitHub Integration (30 seconds)
- **Where:** `/workspaces/:workspaceId/projects/:projectId` (e.g., `QACORE`).
- **Actions:**
  1. Open the **GitHub Repository** card and click **Connect repository** to show manual repository metadata validation (without needing live OAuth), or show a connected repository's status badge and **Webhook Delivery Health** summary (`RECEIVED`, `PROCESSING`, `PROCESSED`, `FAILED`).
- **Transparency note:** Explicitly state that GitHub App OAuth installation and live inbound GitHub webhooks are not part of this local demonstration (they require configured GitHub App credentials and a reachable public webhook URL).

### Segment 8 — Technical Closing (30 seconds)
- **Highlight the architecture:**
  - **Backend:** Java 21 / Spring Boot 4.2 modular monolith (`auth`, `workspace`, `project`, `issue`, `sprint`, `github`, `outbox`, `notification`, `websocket`)
  - **Frontend:** React 19 + TypeScript + Vite + TanStack React Query + STOMP WebSockets + Recharts
  - **Analytics:** Python 3.12+ FastAPI + SQLAlchemy Async + `aio-pika` RabbitMQ consumer
  - **Infrastructure & Reliability:** PostgreSQL 17 (`public` + `analytics` schemas), RabbitMQ 4, MinIO, PostgreSQL transactional outbox, Flyway (`V1`–`V20`) + Alembic (`0001`–`0003`) migrations, and automated CI/security checks (`.github/workflows/ci.yml`)
- **Closing statement:**
  > *"DevPulse was built to demonstrate not just feature development, but production-oriented engineering: reliable event processing, authorization, data consistency, observability, testing, and deployment readiness."*

---

## 3. Implemented Capabilities vs. Current Limitations

| Area | Implemented & Verified | Current Demo / Release Limitation |
| --- | --- | --- |
| **Core Platform & Realtime** | Auth, workspaces, RBAC (`ADMIN`/`MAINTAINER`/`MEMBER`), projects, issues, comments, activity timeline, sprints, STOMP `/ws` sync, and persistent notifications | Live multi-user demo requires two browser profiles/windows if demonstrating cross-session sync |
| **Engineering Analytics** | All 6 metrics (`Sprint Velocity`, `Sprint Burndown`, `Throughput`, `Cycle Time`, `Team Workload`, `Bottlenecks`) in `devpulse-analytics` | Projects created while `devpulse-analytics` was offline or unmigrated require an admin rebuild (`POST /api/v1/analytics/admin/rebuilds`); historical backfill is not automatic |
| **Issue Attachments** | Backend MinIO storage + async cleanup (`storage_cleanup_tasks`) and frontend `IssueAttachmentsSection` UI (`GET .../attachments` + Vitest tests) | Live browser file upload/download/delete still requires a manual browser sanity check (automated Chrome MCP `upload_file` was restricted by MCP workspace-root policy) |
| **GitHub Integration** | Manual repository connection, validation, disconnect, and Webhook Delivery Health UI | GitHub App OAuth and live webhook delivery are not demonstrated locally (`GITHUB_APP_ENABLED=false`, no public webhook tunnel) |
| **CI / Release** | Unified 6-job workflow in [`.github/workflows/ci.yml`](../.github/workflows/ci.yml) and production Compose stack in [`docker-compose.prod.yml`](../docker-compose.prod.yml) | Remote GitHub Actions CI execution and final release sign-off remain pending until pushed/triggered on GitHub |
| **Live Production QA (Free Tier)** | Verified on Vercel + Render (`DevPulse Production QA`, `DPQA`, `DPQA-1` transitioned `TODO → IN_PROGRESS`, `Production Verification Sprint`), live `ISSUE_STATUS_CHANGED` event processed (`processed_count: 0 → 1`, `duplicate_count=0`, `ignored_count=0`, `dead_lettered_count=0`, `last_error: null`), Team Workload updated `{"TODO": 1} → {"IN_PROGRESS": 1}`, 6 analytics endpoints HTTP 200, embedded Tomcat `11.0.29` live (`eba8e07`), `DevPulse CI` #14 **6/6 PASS** (Trivy `0` HIGH/CRITICAL) | Browser-level STOMP `CONNECT`/`CONNECTED`/`SUBSCRIBE`/`MESSAGE` frame verification is **NOT TESTED / UNOBSERVABLE** via Chrome DevTools MCP (manual `Network → WS` confirmation required); Render Free services may spin down after inactivity |

---

## 3A. Live Production Deployment Snapshot (2026-12-26)

- **Frontend (Vercel):** `https://devpulse-frontend-beige.vercel.app` (`eba8e07`, `Ready`; rewrites `/api/*` → backend and `/analytics/*` → analytics via [`vercel.json`](../devpulse-frontend/vercel.json))
- **Backend (Render Free):** `https://devpulse-backend-idiu.onrender.com` (`eba8e07`, `Live`, embedded Apache Tomcat **`11.0.29`** resolving `CVE-2026-118028`)
- **Analytics (Render Free):** `https://devpulse-analytics-z0vw.onrender.com` (`1dbd83b`, `Live`, RabbitMQ consumer active)
- **CI / Security:** `DevPulse CI` [#14](https://github.com/GhodasaraDevam/DevPulse/actions/runs/51913791598) (`eba8e07`) — **6/6 jobs passed**, Trivy `0` HIGH/CRITICAL vulnerabilities across backend, analytics, and frontend.
- **Verified Production QA Dataset:**
  - Workspace: `DevPulse Production QA` (`ba452540-2dfb-4462-8099-5f39f4616ca9`)
  - Project: `Production Verification` (`DPQA`, `eb1cef0d-5ea6-4a74-9034-dbb9aaab2e67`)
  - Sprint: `Production Verification Sprint` (`PLANNED`, `2026-12-26` – `2027-01-09`)
  - Issue: `DPQA-1` (`0bbc52bb-8631-4379-b522-9c4f189e3671`) — `Verify production analytics event processing` (final status **`IN_PROGRESS`**)
- **Verified Production E2E Pipeline & Dashboard:**
  - `DPQA-1` transitioned **once** from `TODO` → `IN_PROGRESS` (`PATCH .../status [200]`); activity entry recorded (`changed status from TODO to IN_PROGRESS`).
  - Analytics consumer processed `ISSUE_STATUS_CHANGED` (`event_id: 6c4224bb-ed09-402a-9ae7-8abff754f770`, `aggregate_id: 0bbc52bb-8631-4379-b522-9c4f189e3671`).
  - Post-transition counters: `processed_count: 0 → 1`, `duplicate_count: 0`, `ignored_count: 0`, `dead_lettered_count: 0`, `last_error: null`.
  - All **6 analytics endpoints** returned HTTP `200`; **Team Workload** `by_status` updated live from `{"TODO": 1}` → `{"IN_PROGRESS": 1}`.
  - Initial QA baseline previously processed 5 events with `duplicate_count=0` and `dead_lettered_count=0`.
- **WebSocket / STOMP Status:**
  - Compiled production bundle (`index-CmpWxxvg.js`, verified on `fb38f3c`+): **Verified** — contains `wss://devpulse-backend-idiu.onrender.com/ws` with no incorrect frontend-host fallback (`devpulse-frontend-beige` absent; Vercel `VITE_WS_URL` configured for Production/Preview).
  - WebSocket HTTP upgrade handshake: **Verified** (previously).
  - Browser-level STOMP `CONNECT` / `CONNECTED` / `SUBSCRIBE` / `MESSAGE` frames: **NOT TESTED / UNOBSERVABLE** — Chrome DevTools MCP `list_network_requests` does not expose a WebSocket resource-type filter or STOMP frame inspector, and script evaluation is disabled (no WS/STOMP errors were observed in Console). Confirm manually in Chrome DevTools (`Network → WS`).
- **Operational Caveat:** Render Free services spin down after inactivity; allow cold-start time on the first API or analytics request before starting a live demo.

---

## 4. Local Demo Troubleshooting

| Symptom | Likely Cause | Fix |
| --- | --- | --- |
| **Frontend shows network errors or login fails immediately** | `devpulse-backend` (`:8080`) or Docker infrastructure (`postgres:5433`, `rabbitmq:5672`, `minio:9000`) is not running. | Run `docker compose up -d`, start `devpulse-backend` with the `dev` Spring profile, and verify `http://localhost:8080/actuator/health` returns `UP`. |
| **Analytics cards show `HTTP 503 — JWT verification is not configured`** | `devpulse-analytics/.env` is missing or `devpulse-analytics` started without `JWT_SECRET`. | Ensure `devpulse-analytics/.env` sets `JWT_SECRET` (matching `application-dev.properties`) and `BACKEND_AUTH_VERIFY_URL=http://localhost:8080/api/v1/workspaces`, then restart `uvicorn`. |
| **Analytics cards show `HTTP 404` and analytics logs show `403 Forbidden` to `:8080`** | `devpulse-analytics` inherited `HTTP_PROXY` / `HTTPS_PROXY` from the shell, routing internal `httpx` requests through a local proxy. | Restart `devpulse-analytics` after running `unset HTTP_PROXY HTTPS_PROXY http_proxy https_proxy`. |
| **Analytics dashboard shows `HTTP 404 — This project does not have an analytics projection yet`** | `analytics` schema is behind Alembic head (e.g., missing `0003_ordering_handoff`) or the project was created before `devpulse-analytics` was running. | Run `.venv/bin/alembic upgrade head` in `devpulse-analytics`, restart `uvicorn`, and trigger a scoped rebuild via `POST /api/v1/analytics/admin/rebuilds` (with `X-Analytics-Admin-Key`) or create a new project/issue/sprint live. |

---

## 5. Immediate Pre-Demo Final Checklist

- [ ] `docker compose ps` shows `postgres`, `rabbitmq`, and `minio` healthy.
- [ ] `http://localhost:8080/actuator/health` returns `{"status":"UP"}`.
- [ ] `devpulse-analytics` started with `unset HTTP_PROXY HTTPS_PROXY http_proxy https_proxy` and `http://localhost:8000/health` returns `{"status":"ok"}` with `consumer.consuming: true`.
- [ ] `http://localhost:5173` loads `/login` cleanly with zero console errors.
- [ ] Signed into `QA Phase17 Workspace` and confirmed `QA Live Analytics (QALIVE)` loads all 6 charts on `/workspaces/:workspaceId/analytics`.
- [ ] Second browser/incognito window ready (optional) for `qa.phase17.member@devpulse.local` RBAC or live WebSocket demo.
