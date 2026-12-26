# DevPulse Production Deployment, Backup & Recovery Runbook

This runbook covers production deployment using [`docker-compose.prod.yml`](../docker-compose.prod.yml), secret generation, backup/restore, migration rollback, and failure recovery.

---

## 1. Environment & Secret Generation

1. Copy the template:
   ```bash
   cp .env.prod.example .env.prod
   chmod 600 .env.prod
   ```
2. Generate strong random secrets (never reuse development values or `replace-with-*` / `change-me` placeholders—`ProductionConfigValidator` and `devpulse-analytics` reject them at startup):
   ```bash
   openssl rand -hex 32   # Use separate outputs for JWT_SECRET, ANALYTICS_ADMIN_API_KEY, GITHUB_WEBHOOK_SECRET
   openssl rand -base64 24 # Use separate outputs for POSTGRES_PASSWORD, RABBITMQ_PASS, MINIO_ROOT_PASSWORD
   ```
3. Set `CORS_ALLOWED_ORIGINS` and `WS_ALLOWED_ORIGINS` to your public HTTPS origin (e.g., `https://devpulse.example.com`) and keep `AUTH_COOKIE_SECURE=true`.
4. Terminate TLS at a trusted reverse proxy/load balancer in front of Nginx (`DEVPULSE_PUBLIC_PORT`, default `80`). If deploying behind an external proxy outside an isolated Docker bridge, narrow `TRUSTED_PROXY_CIDR_REGEX` to your ingress subnet.

---

## 2. Deployment & Post-Deploy Health Verification

```bash
docker compose --env-file .env.prod -f docker-compose.prod.yml up -d --build
docker compose --env-file .env.prod -f docker-compose.prod.yml ps
```

Verify internal service readiness (from the host via `docker compose exec` since internal ports are not published):
```bash
docker compose --env-file .env.prod -f docker-compose.prod.yml exec -T backend curl -sf http://127.0.0.1:8080/actuator/health/readiness
docker compose --env-file .env.prod -f docker-compose.prod.yml exec -T analytics python -c "import urllib.request; print(urllib.request.urlopen('http://127.0.0.1:8000/health/ready').read().decode())"
curl -sf http://127.0.0.1:${DEVPULSE_PUBLIC_PORT:-80}/healthz
```

---

## 3. Database Backup & Restore (PostgreSQL 17: `public` + `analytics`)

Because `devpulse-backend` (`public`) and `devpulse-analytics` (`analytics`) share one PostgreSQL database, back up the full database before every upgrade:

```bash
# Backup (custom format, compressed)
docker compose --env-file .env.prod -f docker-compose.prod.yml exec -T postgres \
  pg_dump -U "$POSTGRES_USER" -Fc "$POSTGRES_DB" > "devpulse_backup_$(date +%Y%m%d_%H%M%S).dump"

# Restore (stop app services first to avoid active connections)
docker compose --env-file .env.prod -f docker-compose.prod.yml stop frontend analytics backend
cat devpulse_backup_YYYYMMDD_HHMMSS.dump | docker compose --env-file .env.prod -f docker-compose.prod.yml exec -T postgres \
  pg_restore -U "$POSTGRES_USER" -d "$POSTGRES_DB" --clean --if-exists
docker compose --env-file .env.prod -f docker-compose.prod.yml up -d
```

For MinIO attachments, back up the `devpulse_prod_minio_data` volume while `backend` is stopped (or mirror the bucket with `mc mirror`).

---

## 4. Migration & Rollback Strategy

- **Flyway (`public` schema, `V1`–`V20`):** Runs automatically on `backend` startup with `ddl-auto=validate`. Flyway Community does not auto-undo; roll back schema changes by restoring the pre-upgrade `pg_dump` or shipping a forward-fix migration.
- **Alembic (`analytics` schema, `0001`–`0003`):** Executed once by the `analytics-migrate` one-shot container (`restart: "no"`) before `analytics` starts. To roll back an analytics schema revision before starting the previous image:
  ```bash
  docker compose --env-file .env.prod -f docker-compose.prod.yml run --rm analytics-migrate \
    alembic downgrade -1
  ```

---

## 5. Failure & Recovery Behavior

| Failure Scenario | Built-In Behavior | Operator Recovery |
| --- | --- | --- |
| **`analytics-migrate` fails** | `analytics` and `frontend` do not start (`service_completed_successfully`). | Inspect `docker compose ... logs analytics-migrate`, fix DB/config or restore backup, then re-run `up -d`. |
| **`backend` fails `ProductionConfigValidator`** | Container exits immediately without printing secrets; `analytics` and `frontend` wait. | Inspect `logs backend`, fix `.env.prod`, run `up -d`. |
| **PostgreSQL / RabbitMQ / MinIO temporary outage** | `backend` and `analytics` readiness probes fail; outbox events remain durable in `public.outbox_events` and retry on recovery. | Restore failing dependency; verify `/actuator/health/readiness` and `/health/ready` recover. |
| **Remote CI Execution** | Not yet triggered remotely (see [CICD.md](CICD.md)). | Commit/push to a PR targeting `main` (or `main`) and inspect the `DevPulse CI` workflow run on GitHub. |

---

## 6. Free-Tier Cloud Deployment & Production QA (2026-12-26)

### Architecture & Live URLs

| Component | Platform | Production URL |
| --- | --- | --- |
| **Frontend** (`devpulse-frontend`) | Vercel | `https://devpulse-frontend-beige.vercel.app` |
| **Backend** (`devpulse-backend`) | Render Free | `https://devpulse-backend-idiu.onrender.com` |
| **Analytics** (`devpulse-analytics`) | Render Free | `https://devpulse-analytics-z0vw.onrender.com` |

- [`devpulse-frontend/vercel.json`](../devpulse-frontend/vercel.json) proxies `/api/:path*` → Render backend and `/analytics/:path*` → Render analytics, with SPA fallback `/(.*)` → `/index.html`.
- Vercel rewrites do **not** proxy WebSockets (`/ws`). For browser real-time STOMP connections in production, `VITE_WS_URL` must be configured at Vercel build time as `wss://devpulse-backend-idiu.onrender.com/ws` (otherwise `resolveWebSocketBrokerUrl()` falls back to same-origin `wss://<frontend-host>/ws`).

### Verified Production QA Dataset

- **Workspace:** `DevPulse Production QA` (`ba452540-2dfb-4462-8099-5f39f4616ca9`)
- **Project:** `Production Verification` (`DPQA`, `eb1cef0d-5ea6-4a74-9034-dbb9aaab2e67`)
- **Sprint:** `Production Verification Sprint`
- **Issue:** `DPQA-1` (`0bbc52bb-8631-4379-b522-9c4f189e3671`) — final status `TODO`

### QA Verification Results

- **Analytics consumer:** Processed **5 events** with `duplicate_count=0` and `dead_lettered_count=0`.
- **Analytics API:** All **6 analytics endpoints** returned HTTP `200`.
- **Dashboard:** Displayed the QA issue (`DPQA-1`) and sprint (`Production Verification Sprint`) correctly.
- **WebSocket HTTP handshake:** Previously verified.
- **Compiled production bundle (`index-CmpWxxvg.js`, commit `fb38f3c4de8f5c5885127d85866ffc2d8ed2aff1`):** **Verified** — `VITE_WS_URL` is baked as `wss://devpulse-backend-idiu.onrender.com/ws` with no incorrect frontend-host fallback (`devpulse-frontend-beige` absent). The Vercel env var (`Production and Preview`, stored as a write-only Secret) was added at `2026-12-26 05:43:54 AM UTC`, 1m 12s before the `05:45:06 AM UTC` Production build.
- **Browser-level STOMP verification (`CONNECT` / `CONNECTED` / `SUBSCRIBE` / `MESSAGE`):** **NOT TESTED / UNOBSERVABLE** — Chrome DevTools MCP `list_network_requests` does not expose a dedicated WebSocket resource filter or STOMP frame inspector, and script evaluation is restricted. Zero `ws://`/`wss://` requests and zero WS/STOMP errors appeared in Console/unfiltered MCP request logs across `/overview`, `/issues`, and `/notifications`. Confirm manually in Chrome DevTools UI (`Network → WS`).

### Operational Caveats (Render Free Tier)

- **Cold starts:** Render Free web services spin down after idle periods; the first request after inactivity incurs noticeable startup latency (and background consumers may briefly lag until the service wakes).
- **WebSocket reconnects:** During backend spin-down/cold starts, STOMP clients reconnect with exponential backoff (`WebSocketManager`).
- **QA data retention:** Preserve the four production QA records above (`DevPulse Production QA`, `DPQA`, `Production Verification Sprint`, `DPQA-1`) unless intentionally retiring the QA workspace.
