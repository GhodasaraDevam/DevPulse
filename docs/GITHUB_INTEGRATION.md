# DevPulse GitHub Integration & Roadmap

This document reflects the **implemented** GitHub integration capabilities in `devpulse-backend` and `devpulse-frontend`, current **known limitations**, and the **planned** GitHub App authorization roadmap.

---

## 1. Implemented Functionality

### Backend (`devpulse-backend`)

#### Repository Connection Lifecycle (`GitHubRepositoryController`, `GitHubRepositoryService`)
- `GET /api/v1/workspaces/{workspaceId}/projects/{projectId}/github` (`ADMIN`, `MAINTAINER`, `MEMBER`)
  - Returns `GitHubRepositoryResponse` (`id`, `workspaceId`, `projectId`, `githubRepositoryId`, `ownerLogin`, `repositoryName`, `fullName`, `htmlUrl`, `defaultBranch`, `installationId`, `connectionMode`, `active`, `createdAt`, `updatedAt`).
- `POST /api/v1/workspaces/{workspaceId}/projects/{projectId}/github` (`ADMIN`, `MAINTAINER`)
  - Registers a manual repository connection (`connectionMode = MANUAL`, gated by `app.github.app.manual-connection-enabled`, default `true`) in `github_repositories` (`UNIQUE (project_id)` and `UNIQUE (github_repository_id)`).
  - Enforces cross-field validation (`ConnectGitHubRepositoryRequest.isHtmlUrl()` and `GitHubUrlValidator.isRepositoryUrlConsistent`) so `htmlUrl` must be `https://github.com/<owner>/<repo>` matching `ownerLogin` and `repositoryName` (case-insensitively).
  - Emits a `GITHUB_REPOSITORY_CONNECTED` outbox event.
- `DELETE /api/v1/workspaces/{workspaceId}/projects/{projectId}/github` (`ADMIN`, `MAINTAINER`)
  - Deletes the `github_repositories` connection row and emits a `GITHUB_REPOSITORY_DISCONNECTED` outbox event. Historical `github_issue_references` and `issue_activities` are retained.

#### GitHub App Installation & Verified Connection (`GitHubAppController`, `GitHubAppInstallationService`)
- `GET /api/v1/workspaces/{workspaceId}/projects/{projectId}/github/app/status` (`ADMIN`, `MAINTAINER`, `MEMBER`)
  - Returns `GitHubAppInstallationStatusResponse` (`appEnabled`, `manualConnectionEnabled`, `installationConnected`, `githubInstallationId`, `accountLogin`, `accountType`, `status`).
- `POST /api/v1/workspaces/{workspaceId}/projects/{projectId}/github/app/install-url` (`ADMIN`, `MAINTAINER`)
  - Generates a 32-byte `SecureRandom` CSRF `state` token, persists only its SHA-256 hash (`github_app_install_states`) bound to `(workspace_id, project_id, user_id)` with a 10-minute TTL, and returns `{ installUrl, expiresAt }`.
- `POST /api/v1/github/app/callback` (authenticated user matching initiating `user_id` + current `ADMIN`/`MAINTAINER` role)
  - Atomically consumes the single-use `state` record, verifies the installation via `GET /app/installations/{installation_id}` (RS256 App JWT), rejects suspended installations, enforces one-installation-per-workspace (`github_installations`), and returns `GitHubAppCallbackResponse`.
- `GET /api/v1/workspaces/{workspaceId}/projects/{projectId}/github/app/repositories` (`ADMIN`, `MAINTAINER`)
  - Lists paginated repositories accessible to the workspace's active installation via `GitHubInstallationTokenManager` (in-memory token cache, 256 lock stripes, 1,000-entry cap) and `GET /installation/repositories`.
- `POST /api/v1/workspaces/{workspaceId}/projects/{projectId}/github/app/connect` (`ADMIN`, `MAINTAINER`)
  - Verifies the selected `githubRepositoryId` is accessible to the workspace's active installation, persists `connectionMode = GITHUB_APP` with `app_installation_id`, and emits `GITHUB_REPOSITORY_CONNECTED`.

#### Issue References API (`GitHubIssueReferenceController`, `GitHubIssueReferenceService`)
- `GET /api/v1/workspaces/{workspaceId}/projects/{projectId}/issues/{issueId}/github-references` (`ADMIN`, `MAINTAINER`, `MEMBER`)
  - Enforces workspace membership and project/issue scoping.
  - Returns `GitHubIssueReferenceListResponse`: `{ items: GitHubIssueReferenceResponse[] }`, ordered by `createdAt DESC`, where each item contains `id`, `referenceType` (`COMMIT` | `PULL_REQUEST`), `externalId`, `title`, `url`, `authorLogin`, `state`, `headSha`, `createdAt`, and `updatedAt`.

#### Webhook Ingestion & Durable Worker (`GitHubWebhookController`, `GitHubSignatureVerifier`, `GitHubWebhookService`, `GitHubWebhookWorker`)
- `POST /api/v1/webhooks/github` (`permitAll()` in `SecurityConfig`, protected by HMAC-SHA256)
  - Verifies `X-Hub-Signature-256` in constant time (`MessageDigest.isEqual`) over exact raw `byte[]` payload bytes using the configured global `app.github.webhook-secret` (`GITHUB_WEBHOOK_SECRET`) before JSON deserialization.
  - Deduplicates deliveries by `X-GitHub-Delivery` (`UNIQUE (github_delivery_id)`), returning `GitHubWebhookResponse` (`deliveryId`, `eventType`, `status`: `ACCEPTED` | `DUPLICATE_ACCEPTED`).
- Background worker (`GitHubWebhookWorker`):
  - Claims eligible deliveries (`status = 'RECEIVED' AND next_attempt_at <= :now`) with `FOR UPDATE SKIP LOCKED` and per-claim `claim_token` UUID fencing (`V11`, `V12`).
  - Processes `push`, `pull_request` (`opened`, `synchronize`, `edited`, `closed`+`merged`), `installation` (`created`, `suspend`, `unsuspend`, `deleted`), and `installation_repositories` (`added`, `removed`) events.
  - For `GITHUB_APP` connections, verifies that the linked `github_installations` record is `ACTIVE` and that `payload.installation.id` (when present) matches `connection.installationId`.
  - Lifecycle transitions:
    - `installation.suspend` / `unsuspend`: transitions `ACTIVE` ↔ `SUSPENDED` (never resurrecting `DELETED`) and emits `GITHUB_APP_INSTALLATION_SUSPENDED` / `GITHUB_APP_INSTALLATION_REACTIVATED`.
    - `installation.deleted`: sets `DELETED`, deactivates (`active = false`) linked `GITHUB_APP` `github_repositories` rows (leaving `MANUAL` connections, `github_issue_references`, and `issue_activities` intact), and emits `GITHUB_APP_INSTALLATION_DELETED`.
    - `installation_repositories.removed` / `added`: deactivates (`active = false`) or restores (`active = true`) only matching `GITHUB_APP` connections without auto-connecting unlinked repositories, emitting `GITHUB_APP_REPOSITORY_ACCESS_REVOKED` / `GITHUB_APP_REPOSITORY_RESTORED`.
  - Retries transient failures with exponential backoff up to `workerMaxAttempts` (default `5`) before transitioning to `FAILED` and recording `last_failed_at` (`V14`); recovers stale `PROCESSING` locks past `workerLockTimeoutSeconds` (default `60s`).

#### Webhook Health & Auditable Manual Retry (`GitHubWebhookObservabilityController`, `GitHubWebhookObservabilityService`)
- `GET /api/v1/workspaces/{workspaceId}/projects/{projectId}/github/webhook-health` (`ADMIN`, `MAINTAINER`)
  - Returns `GitHubWebhookHealthResponse` (`connected`, `totalDeliveries`, `countsByStatus` for `RECEIVED`/`PROCESSING`/`PROCESSED`/`FAILED`, `lastReceivedAt`, `lastProcessedAt`, and up to 10 `recentFailures` as `GitHubWebhookFailureSummary` without exposing raw payloads or tokens).
- `POST /api/v1/workspaces/{workspaceId}/projects/{projectId}/github/deliveries/{deliveryId}/retry` (`ADMIN`, `MAINTAINER`)
  - Acquires a `PESSIMISTIC_WRITE` (`FOR UPDATE`) lock on the delivery row, verifies project/repository ownership, and requires `status == FAILED` (returning `409 Conflict` otherwise).
  - Preserves the original `attempts` counter, transitions `status` to `RECEIVED` (`nextAttemptAt = Instant.now()`) for **one controlled attempt** (if it fails again at `attempts >= workerMaxAttempts`, it returns immediately to `FAILED`), and records an audit entry in `github_webhook_retry_history` (`V14`) with `outcome = 'QUEUED'`.
  - Database-level invariant (`V15`): partial unique index `uq_gh_retry_history_queued` on `github_webhook_retry_history (delivery_id) WHERE outcome = 'QUEUED'` enforces at most one in-flight `QUEUED` retry per delivery. When the worker completes (`PROCESSED`) or permanently fails (`FAILED`), `completeQueuedRetries` updates the `QUEUED` audit row atomically.

#### Flyway Schema Coverage (`V10`–`V17`)
- `V10`: `github_repositories`, `github_webhook_deliveries`, `github_issue_references`
- `V11`: worker scheduling/locking columns (`next_attempt_at`, `locked_at`, `locked_by`) and `head_sha`
- `V12`: `claim_token` per-claim ownership UUID
- `V14`: `last_failed_at` on `github_webhook_deliveries` and `github_webhook_retry_history` audit table (`ON DELETE CASCADE` on delivery, `ON DELETE RESTRICT` on requesting user)
- `V15`: `uq_gh_retry_history_queued` unique partial index on `github_webhook_retry_history (delivery_id) WHERE outcome = 'QUEUED'`
- `V16`: `github_installations`, `github_app_install_states`, `uq_projects_workspace_id`, and `connection_mode` / `app_installation_id` on `github_repositories`
- `V17`: `uq_github_installations_workspace_non_deleted` partial unique index enforcing at most one non-`DELETED` GitHub App installation per workspace

### Frontend (`devpulse-frontend`)
- **Project GitHub Section (`ProjectGitHubSection`, `ConnectGitHubAppDialog`, `ConnectGitHubDialog`, `GitHubAppCallbackPage`, `use-github.ts`):**
  - Displays loading, not-connected, connected (`fullName`, `htmlUrl`, `defaultBranch`, and `GitHub App` vs. `Manual` mode badge), and error/retry states on `/workspaces/:workspaceId/projects/:projectId`.
  - When GitHub App is enabled, provides "Connect via GitHub App" / "Select GitHub repository" workflow (redirecting to GitHub's setup URL, handling `/github/app/callback`, and browsing paginated installation repositories), while preserving manual setup when `manualConnectionEnabled` is `true`.
  - Renders `Webhook Delivery Health` (`totalDeliveries`, status counts, recent failures) and `Retry delivery` confirmation flow for `ADMIN`/`MAINTAINER`.
- **Issue References Panel (`IssueGitHubReferencesSection`):**
  - Displays linked commits and pull requests (`COMMIT`, `PULL_REQUEST`) from `GET .../issues/{issueId}/github-references` in the issue detail view.
- **Real-Time Sync (`workspace-event-router.ts`):**
  - Invalidates `githubKeys.project` and `githubKeys.webhookHealth` on `GITHUB_REPOSITORY_CONNECTED`, `GITHUB_REPOSITORY_DISCONNECTED`, `GITHUB_APP_REPOSITORY_ACCESS_REVOKED`, and `GITHUB_APP_REPOSITORY_RESTORED`.
  - Invalidates issue list, issue detail, issue activity, and `githubKeys.issueReferences` queries on `GITHUB_ISSUE_REFERENCED`.
  - Invalidates workspace projects queries (`['workspaces', workspaceId, 'projects']`) on `GITHUB_APP_INSTALLATION_SUSPENDED`, `GITHUB_APP_INSTALLATION_REACTIVATED`, and `GITHUB_APP_INSTALLATION_DELETED`.

---

## 2. Configuration

GitHub webhook and GitHub App settings are bound via `GitHubProperties` (`app.github.*`) and `GitHubAppProperties` (`app.github.app.*`) in `application.properties`:

| Environment Variable | Application Property | Purpose | Default | Required when App Enabled |
| --- | --- | --- | --- | --- |
| `GITHUB_WEBHOOK_SECRET` | `app.github.webhook-secret` | HMAC-SHA256 secret for `X-Hub-Signature-256` verification | Empty (`dev` profile provides local fallback) | Always required |
| `GITHUB_APP_ENABLED` | `app.github.app.enabled` | Enables GitHub App installation, API client, and repository discovery | `false` | Yes (`true`) |
| `GITHUB_APP_ID` | `app.github.app.app-id` | Numeric GitHub App ID used as RS256 JWT `iss` claim | Unset | Yes |
| `GITHUB_APP_SLUG` | `app.github.app.app-slug` | GitHub App URL slug for `/apps/{slug}/installations/new` | Unset | Yes |
| `GITHUB_APP_PRIVATE_KEY_PEM` | `app.github.app.private-key-pem` | PKCS#8 RSA private key PEM for signing App JWTs | Unset | Yes |
| `GITHUB_APP_API_BASE_URL` | `app.github.app.api-base-url` | Base URL for GitHub REST API | `https://api.github.com` | Has default |
| `GITHUB_APP_API_VERSION` | `app.github.app.api-version` | `X-GitHub-Api-Version` header value | `2022-11-28` | Has default |
| `GITHUB_APP_CONNECT_TIMEOUT_MS` | `app.github.app.connect-timeout-ms` | Outbound HTTP connect timeout (ms, min `100`) | `5000` | Has default |
| `GITHUB_APP_READ_TIMEOUT_MS` | `app.github.app.read-timeout-ms` | Outbound HTTP read timeout (ms, min `100`) | `10000` | Has default |
| `GITHUB_APP_TOKEN_REFRESH_BUFFER_SECONDS` | `app.github.app.token-refresh-buffer-seconds` | Safety buffer before token expiry to trigger refresh | `300` | Has default |
| `GITHUB_MANUAL_CONNECTION_ENABLED` | `app.github.app.manual-connection-enabled` | Allows manual `POST .../github` connections (`MANUAL` mode) | `true` | Optional (`true` by default) |

GitHub App support defaults to **disabled** (`false`) and manual connections remain **enabled** (`true`) by default so local development and existing manual connections work without GitHub App credentials.

---

## 3. Known Limitations

- **Optional Manual Mode Remains Supported:** When `app.github.app.manual-connection-enabled=true` (default), `POST .../github` still accepts unverified manual metadata alongside GitHub App connections.
- **Webhook Event Ordering:** GitHub webhook payloads do not carry a monotonic sequence number; DevPulse uses `X-GitHub-Delivery` deduplication and guards against resurrecting `DELETED` installations, but out-of-order `suspend`/`unsuspend` deliveries follow arrival order.
- **Installation-Level Deliveries & Project Health:** Lifecycle webhooks (`installation`, `installation_repositories`) have `repository_id = NULL`, so they are not surfaced in per-project `webhook-health` / `retry` endpoints (which filter by `repository_id`).
- **Single Global Webhook Secret:** `GitHubSignatureVerifier` uses one global `GITHUB_WEBHOOK_SECRET` (matching GitHub App single-webhook-secret architecture).
- **No Outbound GitHub API Backfill/Sync:** Linked commits and pull requests are populated exclusively from inbound webhooks after a repository is connected; historical commits/PRs are not backfilled via the GitHub API.

---

## 4. Planned Functionality (Proposed — Not Yet Implemented)

1. **Optional Rate-Limit-Aware Backfill Sync (Proposed):**
   - Allow `ADMIN`/`MAINTAINER` to trigger bounded repository commit/PR backfill using cached installation tokens with GitHub API rate-limit handling.
