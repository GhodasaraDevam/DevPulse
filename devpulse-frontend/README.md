# DevPulse Frontend (`devpulse-frontend`)

React 19 + TypeScript + Vite 8 single-page application for DevPulse.

## Prerequisites
- **Node.js:** 20+ (with `npm`)
- Running `devpulse-backend` (default `http://localhost:8080`) and optionally `devpulse-analytics` (default `http://localhost:8000`)

## Setup & Local Development
```bash
cp .env.example .env
npm install
npm run dev
```
The Vite dev server runs on `http://localhost:5173`.

## Environment Variables (`.env.example`)
| Variable | Default | Purpose |
| --- | --- | --- |
| `VITE_API_BASE_URL` | `http://localhost:8080` | Backend REST API origin |
| `VITE_ANALYTICS_BASE_URL` | `/analytics` | Analytics API base path (proxied in dev) |
| `VITE_WS_URL` | `ws://localhost:8080/ws` | STOMP WebSocket endpoint |

## Vite Dev Proxy (`vite.config.ts`)
- `/api` -> `http://localhost:8080`
- `/analytics` -> `http://localhost:8000` (strips `/analytics` prefix)
- `/ws` -> `http://localhost:8080` (`ws: true`)

## Build, Lint & Tests
```bash
npm run build   # runs tsc -b && vite build
npm run lint    # runs eslint .
npm run preview # previews the production build locally
```
There is currently no `npm test` script in `package.json`. However, 32 Node built-in `node:test` suites exist under `tests/*.test.ts` and can be executed directly using:
```bash
node --test tests/*.test.ts
```
These are Node-based tests rather than a configured Vitest/Jest component-testing setup.

## Architecture & Key Routes
- **Authentication:** In-memory JWT access token (`apiClient`) paired with an `HttpOnly` refresh cookie (`/api/v1/auth/refresh`), plus TanStack Query for server state and STOMP (`/topic/workspaces/{workspaceId}/events`, `/user/queue/notifications`) for targeted query invalidation.
- **Routes (`src/app/router.tsx`):**
  - Public: `/login`, `/register`
  - Authenticated: `/workspaces`, `/workspaces/:workspaceId/overview`, `/workspaces/:workspaceId/projects`, `/workspaces/:workspaceId/projects/:projectId`, `/workspaces/:workspaceId/issues`, `/workspaces/:workspaceId/sprints`, `/workspaces/:workspaceId/analytics` (lazy-loaded), `/workspaces/:workspaceId/settings`, `/notifications`, `/github/app/callback`, `/settings`
