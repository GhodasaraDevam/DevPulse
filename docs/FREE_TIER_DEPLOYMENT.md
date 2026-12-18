# DevPulse ₹0 Free-Tier Deployment Guide

A verified, **₹0 ($0)** deployment architecture for recruiter demonstrations without credit cards, paid trials, or sacrificing core functionality.

> **Important:** Free-tier services sleep when idle and are subject to strict monthly compute, memory, and storage quotas. Do **not** claim continuous 24/7 production availability on free tiers.

---

## 1. Architecture & Provider Stack (₹0, Zero Credit Card)

| Component | Provider (Plan) | Cost & Card Policy | Key Limits |
| --- | --- | --- | --- |
| **Frontend (`devpulse-frontend`)** | **Vercel Hobby** | ₹0/mo, no card | 100 GB bandwidth/mo, 1M edge requests/mo, non-commercial use only |
| **Backend (`devpulse-backend`)** | **Render Free Web Service** | ₹0/mo, no card (unless risk-flagged) | 512 MB RAM, 750 shared hrs/mo, 15-min idle spin-down (~1 min cold start), supports TLS + STOMP `wss://` |
| **Analytics (`devpulse-analytics`)** | **Render Free Web Service** | ₹0/mo, no card | Shares the 750-hr Render workspace pool, 512 MB RAM, 15-min idle spin-down (~1 min cold start) |
| **PostgreSQL 17 (`public` + `analytics`)** | **Neon Free Tier** | ₹0/mo, no card | 1 GB storage, 100 CU-hrs/mo, 5 GB egress, auto-suspends after 5 min idle (~1–2s wake) |
| **RabbitMQ 4** | **CloudAMQP Little Lemur** | ₹0/mo, no card | Shared vhost (`amqps://`), 1,000,000 msgs/mo, 20 concurrent connections, 100 queues, 10,000 max queued msgs, 2-month zero-traffic cleanup |
| **Attachment Storage (S3)** | **Backblaze B2 Free** | ₹0/mo, no card (private buckets) | 10 GB storage, S3-compatible endpoint, free egress up to 3× average monthly storage |

> **Rejected Provider:** **Cloudflare R2** was evaluated and rejected because it requires a valid credit card on file before creating any bucket.

---

## 2. Measured Resource Consumption & Memory Budget (Render 512 MB)

Local measurement of the running Spring Boot 4.2 backend (`jcmd VM.info` + `top`) showed **392 MB** resident memory with **~118 MB committed Metaspace** (`18 MB` class space) before peak load. Setting `-Xmx300m` alone leaves `300 + 121 + native/direct buffers` right at the 512 MB cgroup limit, risking OOM kills (`exit 137`).

Use explicit bounds via `JAVA_TOOL_OPTIONS` and `SPRING_PROFILES_ACTIVE=prod,free-tier` ([`application-free-tier.properties`](../devpulse-backend/src/main/resources/application-free-tier.properties)):

```bash
JAVA_TOOL_OPTIONS=-Xms96m -Xmx224m -XX:MaxMetaspaceSize=144m -XX:ReservedCodeCacheSize=48m -XX:MaxDirectMemorySize=32m -XX:+UseSerialGC -Xss256k
```

- **Backend HikariCP:** `DB_POOL_SIZE=5`, `DB_MIN_IDLE=0`, `keepalive-time=0`, `idle-timeout=60000` (releases idle connections so Neon can suspend)
- **Backend Tomcat:** `TOMCAT_MAX_THREADS=25`, `TOMCAT_MIN_SPARE_THREADS=2`
- **Backend RabbitMQ:** `NOTIFICATION_CONCURRENCY=1`, `NOTIFICATION_MAX_CONCURRENCY=1`
- **Analytics Uvicorn & AsyncPG:** single worker (`--workers 1`), `DATABASE_POOL_SIZE=2`, `DATABASE_MAX_OVERFLOW=2`, `RABBITMQ_PREFETCH_COUNT=5`
- **Total PostgreSQL Connections:** `5` (backend) + `4` (analytics) = **9 max connections** against Neon.

---

## 3. Neon Compute & Scale-to-Zero Analysis

Neon pauses compute after **5 minutes of SQL inactivity**. Unbounded 2s–30s polling prevents Neon from scaling to zero while Render is awake.

The `free-tier` Spring profile enables:
1. **Demand-Driven Outbox Publishing + Adaptive Idle Backoff (`OutboxPublisher`):**
   - `OutboxEventService` emits an in-process `OutboxEventPersistedSignal` handled by `@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)` so domain mutations still publish to RabbitMQ in **<50ms**.
   - When idle (`0` rows found), `OutboxPublisher` backs off exponentially up to `360000ms` (6 minutes > Neon's 5-minute auto-suspend), skipping redundant SQL polls until either an `AFTER_COMMIT` event arrives or 6 minutes elapse.
2. **Aligned Background Worker Intervals (`360000ms` / `3600000ms`):**
   - Outbox recovery, GitHub webhook polling/recovery, and MinIO/B2 cleanup polling/reconciliation use `360000ms` (6 min); rate-limit bucket cleanup uses `3600000ms` (1h).

---

## 4. Render 750 Shared-Hours Strategy

- Running `backend` and `analytics` on one Render workspace shares **750 free instance hours/month** (24/7 continuous uptime for 2 services would require 1,488 hrs/mo and exhaust the quota mid-month).
- **Recommended Strategy:**
  - Do **not** use external keep-alive pingers—let both services spin down naturally after 15 minutes of inactivity.
  - Before a live recruiter demo (~2 minutes prior), open `/actuator/health` on the backend and `/health` on analytics once to wake both services and Neon.
  - **Limitation:** While `analytics` is asleep on Render, events published to CloudAMQP queue up durably in `devpulse.analytics.queue` and project automatically as soon as `analytics` wakes.

---

## 5. Backblaze B2 S3 Compatibility

`AttachmentStorageConfig` configures AWS SDK v2 (`2.31.12`) with `.endpointOverride(...)`, `.region(Region.of(properties.getRegion()))`, `.pathStyleAccessEnabled(true)`, and AWS Signature V4.

- Set `MINIO_ENDPOINT=https://s3.<your-b2-region>.backblazeb2.com` and `MINIO_REGION=<your-b2-region>` (do **not** assume `us-east-1`).
- Pre-create the private bucket in Backblaze B2 before starting `devpulse-backend` if using a bucket-scoped Application Key.

---

## 6. Deployment & Migration Order

1. **Provision Neon, CloudAMQP Little Lemur, and Backblaze B2** (private bucket) without adding any payment card.
2. **Run Analytics Alembic migrations once** against Neon (`DATABASE_SCHEMA=analytics`):
   ```bash
   cd devpulse-analytics
   APP_ENV=production DATABASE_URL="postgresql+asyncpg://<user>:<pass>@<neon-host>/<db>?ssl=require" alembic upgrade head
   ```
3. **Deploy `devpulse-backend` on Render** (Docker runtime, `devpulse-backend/Dockerfile`, **Render Health Check Path: `/actuator/health/liveness`**—so Render probes do not query Neon and block scale-to-zero) with env vars from [`.env.free-tier.example`](../.env.free-tier.example). Flyway (`V1`–`V20`) runs automatically on startup.
4. **Deploy `devpulse-analytics` on Render** (Docker runtime, `devpulse-analytics/Dockerfile`, **Render Health Check Path: `/health/live`**—process-only liveness check) with `CORS_ALLOWED_ORIGINS` set to your Vercel origin.
5. **Deploy `devpulse-frontend` on Vercel Hobby** (Root Directory: `devpulse-frontend`, Build: `npm run build`, Output: `dist`).

## 7. Same-Origin Auth & `devpulse-frontend/vercel.json` Rewrites

Because `*.vercel.app` and `*.onrender.com` are on the Public Suffix List (cross-site), `devpulse_refresh_token` (`SameSite=None; Secure`) is blocked by Safari ITP, Chrome Incognito, and browsers with third-party cookies disabled.

[`devpulse-frontend/vercel.json`](../devpulse-frontend/vercel.json) is checked in with the Vite build configuration and an empty `rewrites` array because **Vercel `vercel.json` rewrite destinations do not support environment-variable substitution** and this repository intentionally avoids invented production hostnames.

Before deploying to Vercel, populate `rewrites` in `devpulse-frontend/vercel.json` with your real Render service URLs:
```json
{
  "$schema": "https://openapi.vercel.sh/vercel.json",
  "framework": "vite",
  "buildCommand": "npm run build",
  "outputDirectory": "dist",
  "rewrites": [
    { "source": "/api/:path*", "destination": "https://<your-backend>.onrender.com/api/:path*" },
    { "source": "/analytics/:path*", "destination": "https://<your-analytics>.onrender.com/:path*" }
  ]
}
```
Required alignment in [`.env.free-tier.example`](../.env.free-tier.example):
- **Vercel:** `VITE_API_BASE_URL=` (empty/relative so `/api/*` stays same-origin), `VITE_ANALYTICS_BASE_URL=/analytics` (so the rewrite strips `/analytics` to match FastAPI's `/api/v1/analytics` prefix), `VITE_WS_URL=wss://<your-backend>.onrender.com/ws` (direct STOMP WebSocket connection using the in-memory Bearer token; Vercel HTTP rewrites do not proxy WebSockets).
- **Render Backend:** `AUTH_COOKIE_SAME_SITE=Lax`, `AUTH_COOKIE_SECURE=true`, `CORS_ALLOWED_ORIGINS=https://<your-vercel-app>.vercel.app`, `WS_ALLOWED_ORIGINS=https://<your-vercel-app>.vercel.app`.
- **Local Development:** Unchanged — [`vite.config.ts`](../devpulse-frontend/vite.config.ts) continues proxying `/api`, `/analytics` (prefix-stripped), and `/ws` to `localhost:8080` and `localhost:8000`.

## 8. CloudAMQP Little Lemur Budget

- **Official Limits:** `1,000,000` messages/month, `20` concurrent connections, `100` queues, `10,000` max queued messages.
- **DevPulse Usage:** `3` concurrent connections (`OutboxPublisher`, backend `RabbitListener`, `devpulse-analytics`), `~4–6` channels, `6` queues (3 active + 3 DLQs), `3` consumers, `prefetch=5` (analytics), and `~25,000` messages/month at 500 demo sessions/month.
