# DevPulse — Production Release Evidence Package

**Feature:** Enterprise QA Defect Management  
**Repository:** `GhodasaraDevam/DevPulse`  
**Production Release Commit:** `eb821f6`  
**Pull Request:** [PR #1](https://github.com/GhodasaraDevam/DevPulse/pull/1)  
**CI Verification:** [Run #17, Attempt #2](https://github.com/GhodasaraDevam/DevPulse/actions/runs/51944463219) (6/6 jobs passed)  
**Release Date:** 2026-12-26  
**Release Status:** Verified in Production (Controlled Smoke & Archival Test)

---

## 1. Executive Summary

This package documents the verified production release evidence for **Enterprise QA Defect Management** in DevPulse. The release delivers an end-to-end QA defect lifecycle spanning the Java 21 / Spring Boot backend, the React / TypeScript frontend, and the Python / FastAPI analytics service over a PostgreSQL transactional outbox and RabbitMQ event bus.

Release readiness was established through two distinct verification tiers:

- **CI Verification (Automated):** All 6 jobs in GitHub Actions [Run #17, Attempt #2](https://github.com/GhodasaraDevam/DevPulse/actions/runs/51944463219) passed, covering backend unit/integration tests, frontend tests/lint/build, analytics tests against PostgreSQL 17 and RabbitMQ, clean Flyway + Alembic migrations, container image builds, and security/secret/dependency checks.
- **Production Verification (Live Environment):** Schema migrations (`Flyway V23` and `Alembic 0004_qa_defect_projections`), a controlled E2E smoke test using temporary defect `DPQA-DEF-1`, RabbitMQ event delivery and deduplication, analytics projection updates, and soft-archival via the UI were all verified directly in production with zero duplicate events, zero failed browser requests, and zero console errors.

No secrets, tokens, connection strings, database hostnames, or personal identifiers are included in this document.

---

## 2. Architecture and Production Deployment

### Deployed Services

| Layer | Hosting Platform | Production URL | Responsibility |
| --- | --- | --- | --- |
| Frontend | Vercel | https://devpulse-frontend-beige.vercel.app/ | React/Vite SPA, Bug Register, Defect Detail, QA Dashboard |
| Backend API | Render Free | https://devpulse-backend-idiu.onrender.com | Java 21 / Spring Boot REST API, RBAC, workflow policy, Flyway migrations, outbox publisher |
| Analytics Service | Render Free | https://devpulse-analytics-z0vw.onrender.com | Python 3.12 / FastAPI consumer, Alembic migrations, read-model projections, QA metrics API |
| Database | Neon (PostgreSQL) | _Redacted (managed cloud instance)_ | Independent `public` (Flyway) and `analytics` (Alembic) schemas |
| Event Transport | RabbitMQ | _Redacted (managed broker)_ | Asynchronous domain event delivery between backend outbox and analytics consumer |

### Architecture and Event Flow

```mermaid
flowchart LR
    UI["Frontend (Vercel)<br/>React / Vite SPA"]
    API["Backend (Render Free)<br/>Spring Boot + RBAC"]
    PG_PUB[("Neon PostgreSQL<br/>public schema (Flyway V23)<br/>defects · defect_activities · outbox")]
    MQ["RabbitMQ<br/>Domain Event Broker"]
    CONS["Analytics Service (Render Free)<br/>FastAPI + Event Consumer"]
    PG_ANA[("Neon PostgreSQL<br/>analytics schema (Alembic 0004)<br/>defects · defect_status_history · processed_events")]

    UI -->|REST API| API
    API -->|Single TX write<br/>entity + audit + outbox| PG_PUB
    API -->|Outbox publisher| MQ
    MQ -->|DEFECT_* events| CONS
    CONS -->|Idempotent TX<br/>advisory lock + dedup| PG_ANA
    UI -->|QA Summary / Trends / Workload| CONS
```

---

## 3. Feature Capabilities

The Enterprise QA Defect Management module introduces:

- **Structured Defect Register & Detail Views:** Create, filter, view, and update defects across workspace projects with dedicated keys (e.g., `DPQA-DEF-1`), severity, priority, environment, resolution notes, and linked entities (`devpulse-frontend/src/features/defects/`).
- **Enforced Defect State Machine:** Centralized backend transition policy (`DefectTransitionPolicy.java`) implementing strict allowed transitions, required fields per transition (e.g., `resolutionNotes`, `fixedInBuild`, `duplicateOfDefectId`, `reason`), and separation-of-duties rules. Direct `RESOLVED -> CLOSED` is forbidden; QA must verify first.
- **Collaboration & Evidence Attachments:** Defect comments (`defect_comments`) and evidence attachments (`defect_attachments`) with SHA-256 checksum format checks, 10 MB size constraints, evidence categorization (`REPRO_EVIDENCE`, `FIX_EVIDENCE`, `VERIFICATION_EVIDENCE`, `LOG_FILE`, `OTHER`), and soft-deletion status tracking.
- **Immutable Audit Trail:** Append-only `defect_activities` table capturing actor snapshots, role snapshots, activity type, previous/new JSONB values, reason, metadata, and request ID.
- **Soft Archival & Restoration:** Defects are archived (`is_archived = true`) through the application UI without hard deletion, preserving full audit history while removing archived items from active register and dashboard views.
- **QA Analytics & Dashboards:** Dedicated analytics endpoints (`/api/v1/analytics/workspaces/{workspace_id}/qa/summary`, `/trends`, `/workload`) powering summary KPIs, aging buckets (`0-2d`, `3-7d`, `8-14d`, `15+d`), reopen rates, resolution-time statistics, UTC-bounded daily trends, verification backlog, and QA owner workload.
- **Notifications & Export Support:** Extended notification type constraints for defect lifecycle events (`DEFECT_ASSIGNED`, `DEFECT_QA_ASSIGNED`, `DEFECT_REVIEW_REQUESTED`, `DEFECT_RESOLVED`, `DEFECT_REOPENED`, `DEFECT_VERIFIED`, `DEFECT_CLOSED`, `DEFECT_COMMENTED`) and defect export services.

---

## 4. Database and Migration Evidence

DevPulse enforces **independent schema ownership** inside PostgreSQL: Flyway manages `public`, and Alembic manages `analytics`.

### Public Schema (Flyway — Backend)

- **Production Flyway Version:** `V23` (`devpulse-backend/src/main/resources/db/migration/V23__create_defect_comments_attachments_activities.sql`).
- **Key Artifacts Created by V23:**
  - `defect_comments` with blank-text checks and indexes on `(defect_id, created_at ASC)` and `(author_id)`.
  - `defect_attachments` with unique `storage_key`, SHA-256 regex check, 10 MB size bound, evidence category check, and `ACTIVE`/`PENDING_DELETION` status check.
  - `defect_activities` with 27 constrained activity types, JSONB before/after state snapshots, and a PostgreSQL `BEFORE UPDATE OR DELETE` trigger (`trg_prevent_defect_activity_mutation`) calling `prevent_defect_activity_mutation()` that raises SQLSTATE `23514` to enforce append-only immutability.
  - Updated `chk_notifications_type` constraint on `notifications` to include QA defect notification types.
- **Schema Isolation Check:** Public Flyway `V23` remained unchanged during the production Alembic migration.

### Analytics Schema (Alembic — Analytics Service)

- **Production Alembic Revision:** `0004_qa_defect_projections` (revises `0003_ordering_handoff`; `devpulse-analytics/alembic/versions/0004_qa_defect_projections.py`).
- **Production Tables Verified:**
  - `analytics.defects`
  - `analytics.defect_status_history` (with unique constraint on `event_id`)
- **Seven Explicit Indexes Verified in Production:**
  - On `analytics.defects` (5):
    1. `ix_analytics_defects_ws_proj` on `(workspace_id, project_id)`
    2. `ix_analytics_defects_ws_status` on `(workspace_id, status)`
    3. `ix_analytics_defects_ws_severity` on `(workspace_id, severity)`
    4. `ix_analytics_defects_ws_qa_owner` on `(workspace_id, qa_owner_id)`
    5. `ix_analytics_defects_ws_assignee` on `(workspace_id, assignee_id)`
  - On `analytics.defect_status_history` (2):
    6. `ix_analytics_defect_hist_defect_time` on `(defect_id, occurred_at)`
    7. `ix_analytics_defect_hist_ws_time` on `(workspace_id, occurred_at)`
- **Startup Safety Guarantee:** CI explicitly verifies that `devpulse-analytics/Dockerfile` does **not** run `alembic upgrade head` automatically at container startup; migrations are executed deliberately prior to rollout.

---

## 5. CI Verification

**Workflow:** `.github/workflows/ci.yml` (`DevPulse CI`)  
**Verified Run:** [CI Run #17, Attempt #2](https://github.com/GhodasaraDevam/DevPulse/actions/runs/51944463219) — **All 6 jobs passed**

| Job ID | Job Name | Scope Verified | Tier | Status |
| --- | --- | --- | --- | --- |
| `backend-test` | Backend (Java 21 / Maven) | Full Maven test suite (`./mvnw test -B`) against PostgreSQL 17.12, RabbitMQ 4.4.2, and ephemeral MinIO | CI-only | Passed |
| `frontend-test` | Frontend (React / Vite / Vitest) | `npm ci`, Vitest unit tests, ESLint, TypeScript check, and Vite production build | CI-only | Passed |
| `analytics-test` | Analytics (Python 3.12 / pytest) | Flyway public schema setup, Alembic `upgrade head`, full pytest suite against dual PostgreSQL 17 instances and RabbitMQ 4.4.2 | CI-only | Passed |
| `migration-verification` | Clean Database Migrations (Flyway + Alembic) | Fresh DB `flyway:migrate` + `flyway:validate`, `alembic upgrade head` + `alembic current`, and independent schema ownership check | CI-only | Passed |
| `container-build` | Container Builds & Compose Validation | Production Dockerfiles check, Compose validation, and Buildx builds (no push) for backend, frontend, and analytics | CI-only | Passed |
| `security-and-consistency` | Security, Secrets & Dependency Checks | `actionlint` (v1.7.12), `gitleaks` (v8.25.0), `npm audit --audit-level=high`, `pip-audit`, and offline Trivy scan (`HIGH,CRITICAL`, `--ignore-unfixed`, `--exit-code 1`) | CI-only | Passed |

> **Note:** CI test suites cover broader edge cases (multi-state transitions, export logic, static migration verification, and dual-DB analytics tests) than the single-defect production smoke test.

---

## 6. Production E2E Event-Flow Explanation

### How the Outbox → RabbitMQ → Projection Pipeline Works

1. **Atomic Write (Backend):** When a user creates, transitions, or archives a defect, the backend persists the defect mutation, appends an immutable row to `public.defect_activities`, and writes a domain event envelope (`eventId`, `eventType`, `eventVersion`, `aggregateType`, `aggregateId`, `aggregateSequence`, `occurredAt`, `payload`) to the transactional outbox in PostgreSQL.
2. **Asynchronous Publish (RabbitMQ):** The outbox publisher relays committed events to RabbitMQ without coupling user HTTP latency to analytics availability.
3. **Serialized, Idempotent Consumption (Analytics):** `DomainEventProcessor` (`devpulse-analytics/events/processor.py`) validates the envelope and payload with Pydantic, then inside a single PostgreSQL transaction:
   - Acquires a shared cutover advisory lock (`pg_advisory_xact_lock_shared(hashtext('devpulse_analytics_cutover'))`).
   - Acquires a per-aggregate advisory lock (`pg_advisory_xact_lock(hashtext(aggregate_type), hashtext(aggregate_id))`).
   - Checks/inserts `event_id` via `try_record_processed_event` for strict deduplication. Duplicate events return `status="duplicate"` and skip projection mutation.
   - Applies sequence-aware ordering (`aggregateSequence` precedence over legacy `occurredAt`) inside `EventProjectionRepository.apply_defect_event`.
   - Updates `analytics.defects` and appends `DEFECT_STATUS_CHANGED` rows to `analytics.defect_status_history` (guarded by a unique `event_id` constraint).
4. **Supported Defect Events:** `DEFECT_CREATED`, `DEFECT_UPDATED`, `DEFECT_STATUS_CHANGED`, `DEFECT_ASSIGNEE_CHANGED`, `DEFECT_QA_OWNER_CHANGED`, `DEFECT_DUPLICATED`, `DEFECT_ARCHIVED`, `DEFECT_RESTORED`.

### Production Smoke Test Observations

- One temporary defect (`DPQA-DEF-1`) was created through the production UI.
- `DEFECT_CREATED` was published and consumed.
- Exactly one permitted transition was executed: `NEW → DEFERRED`.
- `DEFECT_STATUS_CHANGED` was published and consumed.
- `analytics.defects` and `analytics.defect_status_history` updated as expected.
- Bug Register and QA Dashboard displayed accurate results matching the projection state.
- **Zero** duplicate events were recorded.
- **Zero** failed browser requests and **zero** console errors occurred.

---

## 7. RBAC and Workspace Isolation

Security boundaries are enforced across both backend and analytics APIs:

- **Workspace Isolation:** Every defect and QA analytics query is scoped by `workspace_id`. Analytics routes enforce `Depends(require_workspace_member)` before loading projections (`devpulse-analytics/api/v1/qa_analytics.py`), and calculator functions additionally filter by `d.workspace_id == workspace_id` (`devpulse-analytics/analytics/qa_calculator.py`).
- **Cross-Workspace Outsider Access (`404`):** `DefectExceptionHandler` maps `WorkspaceNotFoundException`, `ProjectNotFoundException`, `DefectNotFoundException`, `DefectCommentNotFoundException`, `DefectAttachmentNotFoundException`, and `DefectLinkNotFoundException` to HTTP `404 Not Found` (`not_found`), avoiding resource-existence leakage to outsiders.
- **Role-Based Permissions (`403`):** `DefectTransitionPolicy` restricts transitions by `QaRole` (`QA`, `QA_LEAD`, `PROJECT_MANAGER`, `DEVELOPER`) and workspace admin status, returning `403 Forbidden` via `InsufficientWorkspaceRoleException`.
  - Separation of duties: the user who proposed a `NOT_A_BUG` / `CANNOT_REPRODUCE` disposition cannot confirm it from `PENDING_QA_REVIEW`, and the developer who resolved a defect cannot verify it (`RESOLVED → VERIFIED`).
  - Assignee-scoped transitions: only the assigned `DEVELOPER` (or workspace admin) can move `TRIAGED → IN_PROGRESS` or `IN_PROGRESS → RESOLVED`.
- **Optimistic Concurrency (`409`):** `DefectVersionConflictException` and `ObjectOptimisticLockingFailureException` return HTTP `409 Conflict` to prevent lost updates.
- **Scope Caveat:** No security certification or independent third-party penetration test was performed for this release.

---

## 8. Audit History and Archival Behavior

### Database-Enforced Immutability

In `public.defect_activities`, row mutation is blocked at the PostgreSQL layer by `trg_prevent_defect_activity_mutation` (`BEFORE UPDATE OR DELETE`). Any attempted update or delete raises an exception (`ERRCODE = '23514'`), ensuring historical audit records remain append-only.

### Production Archival Verification (`DPQA-DEF-1`)

- Temporary defect `DPQA-DEF-1` was archived through the normal application UI (no manual database edits and no hard deletion).
- `is_archived=true` was verified in the data store.
- `DEFECT_ARCHIVED` was published and consumed exactly once.
- **Three immutable audit activities** remained intact for `DPQA-DEF-1`.
- The analytics projection (`analytics.defects`) reflected `is_archived=true`.
- Active Bug Register and QA Dashboard returned **zero** defects after archival.

---

## 9. Verification Results Table

| Verification Area | Evidence / Check | Environment | Result |
| --- | --- | --- | --- |
| Release CI Pipeline | [Run #17, Attempt #2](https://github.com/GhodasaraDevam/DevPulse/actions/runs/51944463219) (all 6 jobs) | GitHub Actions CI | **PASS** |
| Backend Tests | `backend-test` (`./mvnw test -B` w/ PG 17, RMQ 4.4.2, MinIO) | GitHub Actions CI | **PASS** |
| Frontend Tests & Build | `frontend-test` (Vitest, ESLint, TypeScript, Vite build) | GitHub Actions CI | **PASS** |
| Analytics Tests | `analytics-test` (pytest w/ dual PG 17 & RMQ 4.4.2) | GitHub Actions CI | **PASS** |
| Clean Migration Check | `migration-verification` (Flyway migrate/validate + Alembic head) | GitHub Actions CI | **PASS** |
| Container & Compose Build | `container-build` (3 images built, no auto-Alembic at startup) | GitHub Actions CI | **PASS** |
| Security & Secret Scans | `security-and-consistency` (`actionlint`, `gitleaks`, `npm audit`, `pip-audit`, offline Trivy) | GitHub Actions CI | **PASS** |
| Public Schema Migration | Flyway `V23` intact and unchanged during Alembic upgrade | Production (Neon) | **PASS** |
| Analytics Schema Migration | Alembic `0004_qa_defect_projections`, 2 tables, 7 explicit indexes | Production (Neon) | **PASS** |
| Defect Creation E2E | `DPQA-DEF-1` created via UI; `DEFECT_CREATED` published & consumed | Production | **PASS** |
| Workflow Transition E2E | `NEW → DEFERRED`; `DEFECT_STATUS_CHANGED` published & consumed | Production | **PASS** |
| Event Deduplication | Zero duplicate events across E2E and archival flows | Production | **PASS** |
| Frontend Runtime Health | Zero failed browser requests; zero console errors | Production (Vercel) | **PASS** |
| Soft Archival & Audit Integrity | `is_archived=true`; `DEFECT_ARCHIVED` consumed once; 3 audit rows intact; active views show 0 defects | Production | **PASS** |

---

## 10. Known Limitations

1. **Render Free Cold-Start Delay:** Both backend and analytics services run on Render Free tier. An observed cold-start delay of approximately **three minutes** can occur when waking idle services.
2. **Single-Defect Production Smoke Test:** Production E2E verification intentionally used one dedicated temporary defect (`DPQA-DEF-1`) to keep production clean and avoid polluting live state. Multi-defect and complex transition paths are covered by CI integration tests rather than repeated in production.
3. **No Load Test or Penetration Test:** Neither a production load/stress test nor an independent penetration test was performed as part of this release.
4. **Metric-Definition Review Item (`DEFERRED` Status):** In the observed QA Dashboard summary, `DEFERRED` defects were counted under **Resolved / Closed**. In code (`devpulse-analytics/analytics/qa_calculator.py`), `CLOSED_DISPOSITIONS` intentionally includes `"DEFERRED"` alongside `"RESOLVED"`, `"VERIFIED"`, `"CLOSED"`, `"NOT_A_BUG"`, `"DUPLICATE"`, and `"CANNOT_REPRODUCE"`. This is documented as a **metric-definition review item** (whether deferred defects should be reported separately from resolved/closed), not a confirmed software defect.

---

## 11. Interview Talking Points

- **Transactional Outbox + Event-Driven CQRS:** Writes commit defect state, immutable audit rows, and outbox events in one PostgreSQL transaction; RabbitMQ decouples delivery; the Python analytics service maintains read projections (`analytics.defects` and `analytics.defect_status_history`) independently.
- **Idempotency & Concurrency Safety:** The analytics consumer uses PostgreSQL advisory locks (a shared cutover lock plus per-aggregate exclusive locks), a `processed_events` deduplication table, a unique `event_id` constraint on status history, and `aggregateSequence` ordering precedence to remain safe under retries and out-of-order delivery.
- **Independent Schema Ownership:** Java/Flyway owns `public` (`V23`) while Python/Alembic owns `analytics` (`0004_qa_defect_projections`). Docker startup does not auto-run migrations, and CI validates both chains from a clean PostgreSQL 17 database.
- **Enforcement at Multiple Layers:** Workflow rules and separation of duties are enforced in domain code (`DefectTransitionPolicy.java`), audit immutability is enforced at the database layer via a PostgreSQL trigger (`trg_prevent_defect_activity_mutation`), and cross-workspace requests return `404` to avoid leaking resource existence.
- **Engineering Pragmatism & Honesty:** The release clearly separates CI-verified breadth from controlled production smoke testing, documents Render Free cold-start characteristics (~3 minutes), flags the `DEFERRED` disposition metric definition for review, and avoids claiming unperformed load tests or security certifications.

---

## 12. Evidence Recording Index

See [docs/evidence/README.md](evidence/README.md) for the complete index of release recordings, what each demonstrates, verification date, and current availability status.

| Filename | Description | Availability |
| --- | --- | --- |
| `recording_7.mp4` | Production migration preflight | PENDING |
| `recording_8.mp4` | Production defect creation | PENDING |
| `recording_9.mp4` | Production E2E verification | PENDING |
| `recording_10.mp4` | Production archival verification | PENDING |

---

## 13. Final Release Status and Date

- **Release Status:** **Verified in Production** (CI 6/6 passed; controlled production migration, E2E smoke test, and soft-archival verification passed; evidence recordings pending local attachment).
- **Verification Date:** `2026-12-26`
- **Production Release Commit:** `eb821f6`

---

## 14. Post-Release Hardening & Local Integrated Verification (2027-01-02)

### Merged Follow-Up PRs on `main` (HEAD `2341c5f607fcc9286f1c3904c00c552b9b1987ab`)

| PR | Merge Commit | Scope | Verified CI Evidence |
| --- | --- | --- | --- |
| [PR #2](https://github.com/GhodasaraDevam/DevPulse/pull/2) | `c00c1b6` | Production Release Evidence Package (docs only) | `DevPulse CI #19` — 6/6 passed |
| [PR #3](https://github.com/GhodasaraDevam/DevPulse/pull/3) | `0086fc2` | Analytics defect projection rebuild & reconciliation (no migration) | `DevPulse CI #21` — 6/6 passed (`75 passed, 0 skipped, 0 failed` on dual PG 17.12 + RMQ 4.4.2) |
| [PR #5](https://github.com/GhodasaraDevam/DevPulse/pull/5) | `bd20556` | Backend `WorkspaceRoutingResolver` routing for all 11 `DEFECT_*` domain events | `DevPulse CI #24` — 6/6 passed (Surefire `226/226` passed on PR #5 head `fb79c40`) |
| [PR #4](https://github.com/GhodasaraDevam/DevPulse/pull/4) | `2341c5f` | Frontend QA page component tests & defect WebSocket invalidation | `DevPulse CI #25` — 6/6 passed (Vitest `8/8` files, `28/28` tests, ESLint, `tsc -b`, Vite build) |

### Local API & Recovery Verification (`localhost` Only — No Production Changes)

- **Dedicated test workspace:** `35696725-017b-4427-9915-a3684c06251c` (`E2E QA Defect Verification 20270102234438`), project `E2EQA` (`b0016e34-fcfa-4005-8f7e-05d88d125036`), defect **`E2EQA-DEF-1`** (`6433e039-e6ce-4faa-9b86-e88a085b0b3d`).
- **API Verification (`PASS` — 15/15 core checks):**
  - Account registration (`201, 201`), workspace/project creation (`201, 201`), member + `DEVELOPER` QA role setup (`201, 200`).
  - Defect creation (`201`) and cross-account read (`200`).
  - Full lifecycle transitions: `NEW → TRIAGED → IN_PROGRESS → RESOLVED → VERIFIED → CLOSED` (all `200`).
  - Direct `RESOLVED → CLOSED` blocked (`409 Conflict`).
  - `DEVELOPER` self-verification `RESOLVED → VERIFIED` blocked (`403 Forbidden`).
  - Immutable audit history intact (`200`, `6` rows).
  - Cross-workspace outsider access blocked (`404 Not Found`).
  - Soft archival via normal API (`200`, `archived=true`).
- **Local Analytics Migration (`localhost:5433` only):**
  - Upgraded `analytics` schema from `0003_ordering_handoff` to `0004_qa_defect_projections (head)`.
  - Verified both tables (`analytics.defects`, `analytics.defect_status_history`) and all 7 explicit indexes (+ 3 PK/unique indexes).
- **Analytics Projection Recovery (`PASS`):**
  - Rebuild run `b0309a71-1f89-49f1-9aea-2b64130d2ef1` (`POST /api/v1/analytics/admin/rebuilds`): **`COMPLETED`** (`92 ms`, `workspaces_processed=1`, `projects_processed=1`, `defects_processed=1`, `defect_history_processed=5`).
  - Reconciliation (`GET /api/v1/analytics/admin/reconciliation?workspace_id=35696725-017b-4427-9915-a3684c06251c`): **`COMPLETED`**, `complete=true`, **`total_discrepancies=0`** (`source_defect_count=1`, `projected_defect_count=1`, `missing_defects=0`, `stale_defects=0`, `archive_mismatches=0`, `status_mismatches=0`, `workspace_mismatches=0`, `orphaned_defects=0`, `history_mismatches=0`).
  - Active QA summary (`calculate_qa_defect_summary`): **`total_defects=0`**, `open=0`, `resolved_or_closed=0` (archived defect excluded).
- **Outstanding Local DLQ Status (`devpulse.analytics.dlq`):**
  - **47 total messages** remain in `devpulse.analytics.dlq` (`40` pre-existing older dev messages + `7` `DEFECT_*` messages generated before the local `0004` migration was applied).
  - No DLQ messages were purged, acknowledged, deleted, or manually replayed. Recovery of the E2E workspace projection was performed via the supported authoritative rebuild workflow (`b0309a71-1f89-49f1-9aea-2b64130d2ef1`); the 40 older messages were **not** claimed as recovered.

### Distinction: API / STOMP Verification vs. Visual Browser UI

| Check | Status | Reason |
| --- | --- | --- |
| Local backend API lifecycle, RBAC, audit, isolation, archival | **PASS** | Verified live against local backend (`PID 50896` on `:8080`). |
| Local analytics migration, rebuild & reconciliation | **PASS** | Verified live against local PostgreSQL `:5433` (`0` discrepancies). |
| Comment regression (`content` + `internal`) & internal comment RBAC | **PASS** | Fresh Option A accounts (`workspace_id=7b0b2861-7aee-49fe-8e53-5cee8cdbe688`, defect `E2ES-DEF-1`): public comment (`201`), internal QA comment (`201`), `DEVELOPER` internal comment blocked (`403`), activity history includes `DEFECT_CREATED`, `COMMENT_ADDED` ×2, `DEFECT_ARCHIVED`. |
| Dual-session live STOMP over WebSocket (`ws://localhost:8080/ws`) | **PASS** | Both sessions connected (`CONNECTED`), received live `WORKSPACE_CREATED`, `PROJECT_CREATED`, `DEFECT_CREATED`, `DEFECT_COMMENT_CREATED` ×2 broadcasts; cross-workspace subscription rejected (`ERROR` frame); reconnected Session B received live `DEFECT_ARCHIVED`. Analytics live consumer processed events cleanly (`processed=6`, `dup=0`, **zero new DLQ events** — count remained `7` from pre-migration run), `/qa/summary` returned `total_defects=0` (archived), `/reconciliation` returned `total_discrepancies=0`. |
| Visual two-tab Chrome React UI verification | **NOT RUN** | Backend STOMP protocol & frontend React Query invalidation unit tests (`defect-realtime.test.ts`, 5/5) are both verified independently; visual two-tab Chrome UI run was not executed in this closure pass. |
| Production browser verification of PR #3/#4/#5 | **NOT CLAIMED** | Local verification only (`localhost:5433` / `:8080` / `:8000`). |
