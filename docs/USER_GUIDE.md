# DevPulse User Guide

This guide walks through DevPulse features using the actual routes and UI labels in `devpulse-frontend`.

## 1. Authentication (`/login`, `/register`)
- **Register:** Visit `/register` and enter your full name, email, and password.
- **Log in:** Visit `/login` with your email and password. Sessions use an in-memory access token and an HTTP-only refresh cookie; expired access tokens refresh automatically.

## 2. Workspaces (`/workspaces`, `/workspaces/:workspaceId/overview`, `/workspaces/:workspaceId/settings`)
- **Select or create a workspace:** `/workspaces` lists your workspaces. Click **Create workspace** to start a new workspace (you are assigned `ADMIN`).
- **Overview:** `/workspaces/:workspaceId/overview` summarizes workspace details and quick navigation.
- **Members & Roles (`ADMIN`):** Go to **Workspace Settings** (`/workspaces/:workspaceId/settings`) to add members by email, change roles (`ADMIN`, `MAINTAINER`, `MEMBER`), remove members, or delete the workspace.

## 3. Projects (`/workspaces/:workspaceId/projects`, `/workspaces/:workspaceId/projects/:projectId`)
- **Create a project (`ADMIN` / `MAINTAINER`):** Open **Projects**, click **Create project**, and provide a name, unique project key (e.g., `CORE`), and optional description.
- **Project Details:** Click any project to open `/workspaces/:workspaceId/projects/:projectId`.
  - `ADMIN`/`MAINTAINER` can change project status (`ACTIVE`, `ON_HOLD`, `ARCHIVED`), edit details, or delete the project in **Danger Zone**.
  - `MEMBER` views project details in read-only mode.

## 4. Issues (`/workspaces/:workspaceId/issues`)
- **Create an issue:** Click **Create issue**, select the project, title, type (`TASK`, `BUG`, `STORY`, `EPIC`), priority, and optional assignee/description.
- **Search & Filter:** Filter by project, status (`TODO`, `IN_PROGRESS`, `IN_REVIEW`, `DONE`), priority, type, or search text.
- **Edit, Comment, Attach & Activity:** Open an issue to update fields, post/edit/delete comments, upload/download/delete attachments (stored in MinIO), and inspect the chronological **Activity** timeline (which also records `Commit linked`, `PR opened`, `PR updated`, and `PR merged` events from GitHub webhooks).

## 5. Sprints (`/workspaces/:workspaceId/sprints`)
- **Manage sprints (`ADMIN` / `MAINTAINER`):** Create a sprint with start/end dates, assign backlog issues to the sprint, **Start sprint**, and **Complete sprint** (completing moves unfinished issues back to the backlog).
- **View (`MEMBER`):** All members can view sprint progress and assigned issues.

## 6. Notifications & Real-Time Updates (`/notifications`)
- **Real-time sync:** Open two browser sessions in the same workspace—creating/updating projects, issues, sprints, comments, or GitHub links updates the other session automatically via `/ws` STOMP events.
- **Notifications:** The topbar bell shows unread notifications; click **Notifications** (`/notifications`) to view or mark items as read.

## 7. Analytics (`/workspaces/:workspaceId/analytics`)
- Select a project to view 6 metrics powered by `devpulse-analytics`:
  1. **Sprint Velocity** (planned vs. completed story points/issues per sprint)
  2. **Sprint Burndown** (remaining work across sprint dates; selectable by sprint)
  3. **Throughput** (issues completed over a configurable date range)
  4. **Cycle Time** (average/median hours from `IN_PROGRESS` to `DONE`)
  5. **Team Workload** (open issues grouped by assignee)
  6. **Bottlenecks** (issues exceeding configurable hours in `TODO`, `IN_PROGRESS`, or `IN_REVIEW`)
- *Note:* Analytics projections update asynchronously via RabbitMQ and are eventually consistent.

## 8. GitHub Repository Integration (`/workspaces/:workspaceId/projects/:projectId`)
- **GitHub App Connection (`ADMIN` / `MAINTAINER`, when GitHub App is enabled):**
  1. In the **GitHub Repository** card, click **Connect via GitHub App** (or **Select GitHub repository** if the workspace already has an active installation).
  2. Completing GitHub App installation redirects back to `/github/app/callback` (**GitHub App Setup**), which validates the single-use `state`, verifies the installation against GitHub, and returns to the project page.
  3. Choose an accessible repository in the **Connect GitHub App** dialog and confirm to link it in `GITHUB_APP` mode.
- **Manual Connection (`ADMIN` / `MAINTAINER`, fallback when enabled):** Click **Manual setup** (or **Connect repository** when GitHub App is disabled) and enter the GitHub repository ID, owner login, repository name, repository URL (`https://github.com/<owner>/<repo>`), and optional default branch / installation ID.
  - *Limitation:* Manual metadata is stored without GitHub API verification.
- **Installation & Repository Availability States:**
  - **Connected:** Active connection with repository link, default branch badge, and mode badge (`GitHub App` or `Manual`).
  - **Suspended / Unavailable:** If a GitHub App installation is suspended or deleted, or repository access is removed via GitHub webhooks, the card displays a **Suspended** or **Unavailable** badge and disables new GitHub App repository operations until restored. Historical issue references and activity remain preserved.
- **Disconnect (`ADMIN` / `MAINTAINER`):** Click **Disconnect repository** and confirm. Historical GitHub issue activity and reference records are retained.
- **GitHub Issue References (Issue Detail Panel):** Open an issue to view linked commits and pull requests (`PR` / `COMMIT`, state badge, branch, author, and external link) in the issue's GitHub references section.
- **Webhook Delivery Health & Controlled Retry (`ADMIN` / `MAINTAINER`):** Expand **Webhook Delivery Health** in the **GitHub Repository** card to inspect delivery status counts (`RECEIVED`, `PROCESSING`, `PROCESSED`, `FAILED`) and recent deliveries. For `FAILED` deliveries, click **Retry delivery** and confirm **Queue retry** to enqueue one controlled retry attempt.
- **Read-only (`MEMBER`):** Members can view connected repository metadata, status badges, and issue GitHub references, without connect, disconnect, or retry controls.

## 9. Account Settings (`/settings`)
- Visit `/settings` to inspect your signed-in profile and active session details.
