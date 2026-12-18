# DevPulse Requirements Specification

## 1. Functional Requirements

| Category | Implemented Capabilities | Role Restrictions & Notes |
| --- | --- | --- |
| **1. Authentication & Session Management** | Register (`POST /api/v1/auth/register`), login (`POST /api/v1/auth/login`), refresh token rotation (`POST /api/v1/auth/refresh` via HTTP-only cookie), logout (`POST /api/v1/auth/logout`). Single-flight refresh in frontend `apiClient`. | Public auth endpoints; protected routes require valid JWT access token. |
| **2. Workspace Management** | Create, list, view, update, and delete workspaces (`/api/v1/workspaces`). | Any authenticated user can create a workspace (becomes `ADMIN`). Update/delete require `ADMIN`. |
| **3. Workspace Membership & RBAC** | List members, add member by email, update member role (`ADMIN`, `MAINTAINER`, `MEMBER`), remove member. Final-admin protection (`409 Conflict` if removing/demoting the last `ADMIN`). | View members: all members. Add/update role/remove: `ADMIN` only. |
| **4. Project Management** | Create, list (paginated), view, update name/description, update status (`ACTIVE`, `ARCHIVED`, `ON_HOLD`), and delete projects (`/api/v1/workspaces/{workspaceId}/projects`). | View: all members. Create/update/status/delete: `ADMIN` and `MAINTAINER`. |
| **5. Issue Management** | Create, list, search/filter (status, priority, type, assignee, sprint, text), update details, transition status (`PATCH .../issues/{issueId}/status`) and priority, assign user, manage labels, and delete issues. | View/create/edit/transition: all workspace members. Delete issue & manage labels: `ADMIN` and `MAINTAINER`. |
| **6. Sprint Management** | Create, list, view, edit, start, complete, and delete sprints; assign and remove issues from sprints. | View: all members. Create/edit/start/complete/delete/assign/remove: `ADMIN` and `MAINTAINER`. |
| **7. Comments & Activity History** | Add, edit, and delete issue comments; view chronological issue activity timeline (including `GITHUB_*` activities). | All workspace members can comment; comment edit/delete is restricted to author/admin rules enforced by backend. |
| **8. Attachments** | Upload, download, and delete issue file attachments backed by MinIO (`issue_attachments` + `storage_cleanup_tasks`). | All workspace members can view/upload; deletion follows backend authorization. |
| **9. Real-Time Updates** | STOMP over WebSocket (`/ws`) subscribing to `/topic/workspaces/{workspaceId}/events`. Event deduplication and targeted React Query cache invalidation. | Requires valid JWT on STOMP `CONNECT` and workspace membership. |
| **10. Notifications** | Persistent user notifications triggered via RabbitMQ (`devpulse.notifications.queue`) and delivered over STOMP `/user/queue/notifications`, unread badge count, mark single/all as read. | Scoped to the authenticated recipient user. |
| **11. Analytics** | Six project metrics: Sprint Velocity, Sprint Burndown, Throughput, Cycle Time, Team Workload, and Bottlenecks (`/api/v1/analytics/...`). | Accessible to all workspace members (`require_workspace_member`). Eventually consistent via RabbitMQ. |
| **12. GitHub Integration** | Connect/view/disconnect project repositories via GitHub App installation (`GITHUB_APP` mode with single-use `state`, RS256 JWT, in-memory installation token manager, and repository discovery) or manual metadata (`MANUAL` mode, configurable); HMAC-SHA256 webhook receiver (`push`, `pull_request`, `installation`, `installation_repositories`) linking commits/PRs and syncing installation/repository status; issue references REST API (`GET .../github-references`); webhook health & controlled retry (`GET .../webhook-health`, `POST .../deliveries/{deliveryId}/retry`). | Connect/disconnect, GitHub App setup/discovery, webhook health & retry: `ADMIN` and `MAINTAINER`. View repo status & issue references: all members. **Planned/Deferred:** Historical commit/PR backfill sync via GitHub API. |

> **Note:** `KanbanBoardController` exists in `devpulse-backend` (`GET /api/v1/workspaces/{workspaceId}/projects/{projectId}/board`), while the frontend currently surfaces issues via the list/detail and sprints views rather than a dedicated Kanban board route. Issue status transitions are handled via `PATCH /api/v1/workspaces/{workspaceId}/projects/{projectId}/issues/{issueId}/status`.

## 2. Non-Functional Requirements

- **Security:** BCrypt password hashing, short-lived JWT access tokens + rotating HTTP-only refresh cookies, backend-enforced workspace RBAC (`WorkspaceAuthorizationService`), constant-time HMAC-SHA256 webhook signature verification (`GitHubSignatureVerifier`), and non-privileged error messages (`normalizeApiError`).
- **Reliability & Data Consistency:** PostgreSQL transactional outbox (`outbox_events`) and durable webhook worker (`github_webhook_deliveries`) using `FOR UPDATE SKIP LOCKED`, `claim_token` ownership checks, exponential backoff, and stale-lock recovery.
- **Separation of Concerns:** Dedicated `analytics` schema managed independently by Alembic and FastAPI; S3/MinIO object cleanup decoupled via `storage_cleanup_tasks`.
- **Responsiveness & Accessibility:** Responsive Tailwind CSS v4 layouts verified across Desktop (`1440×900`), Tablet (`768×1024`), and Mobile (`375×812`), plus focus management and Escape-to-close modal accessibility.
- **Testability:** Backend unit and isolated PostgreSQL/RabbitMQ integration suites (`./mvnw test`), analytics `pytest` suite, and frontend TypeScript/Vite build and ESLint verification (`npm run build`, `npm run lint`).

## 3. User Roles and Permissions Matrix

| Capability | `ADMIN` | `MAINTAINER` | `MEMBER` |
| --- | :---: | :---: | :---: |
| View workspaces, projects, issues, sprints, analytics, GitHub status | Yes | Yes | Yes |
| Update/delete workspace & manage members/roles | Yes | No | No |
| Create/edit/archive/delete projects | Yes | Yes | No |
| Connect/disconnect project GitHub repository | Yes | Yes | No |
| Create/edit/transition issues, upload attachments, comment | Yes | Yes | Yes |
| Delete issues & manage project labels | Yes | Yes | No |
| Create/edit/start/complete/delete sprints & assign/remove sprint issues | Yes | Yes | No |
