# DevPulse Phase 18A — Zero-Cost Provider Readiness & Deployment Preflight

**Verification Date:** 2026-12-19  
**Repository State:** Branch `main`, HEAD `21f9acf0994b6857b59e4134c7554d16ad6d7160`, clean working tree prior to this document.  
**Mode:** Strictly read-only preflight. No cloud resources provisioned, no billing enabled, no code/migrations/volumes modified.

---

## 1. Executive Verdict

**CONDITIONAL**

A **₹0 / $0** deployment with **zero credit card** is realistically achievable across the selected 5-provider stack (Vercel Hobby, Render Free ×2, Neon Free, CloudAMQP Little Lemur, Backblaze B2 Free). No payment-method blockers were found on any chosen provider.

However, **two Dockerfile port-binding adjustments** (or matching Render env-var/start-command overrides), **one Alembic TLS URL check**, and **populating real Render URLs in `devpulse-frontend/vercel.json`** must be handled in Phase 18B before live deployment.

---

## 2. Provider Comparison Table (Verified 2026-12-19)

| Component | Provider / Plan | Payment Method? | Free Quota & Core Limits | Overage / Exhaustion Behavior | Closest Region to India | Retention / Inactivity Policy | Source |
| --- | --- | --- | --- | --- | --- | --- | --- |
| **Frontend** | **Vercel Hobby** | No | Personal/non-commercial use only; 2,048 routes/deployment; no auto-billing | Throttles/pauses resource until cycle resets; $0 charge | Global Edge CDN | Permanent free; no commercial use | [vercel.com/docs/limits](https://vercel.com/docs/limits/overview) |
| **Backend** | **Render Free Web Service** | No | 512 MB RAM, shared CPU (<1 vCPU), **750 free instance-hours/mo shared per workspace**, Docker supported, TLS + `wss://`, no persistent disks, no free background workers | Suspends free services until next calendar month; no auto-billing | Singapore (`singapore`) | Spins down after **15 min idle** (~1 min cold start) | [render.com/docs/free](https://render.com/docs/free) |
| **Analytics** | **Render Free Web Service** | No | Shares the workspace's **750 hrs/mo** & same 512 MB RAM / Docker limits | Suspends free services until next calendar month; no auto-billing | Singapore (`singapore`) | Spins down after **15 min idle** (~1 min cold start) | [render.com/docs/free](https://render.com/docs/free) |
| **PostgreSQL 17** | **Neon Free** | No | **100 CU-hrs/mo**, **1 GB storage/project**, **5 GB egress/mo**, up to 10 branches, max 2 CU, PostgreSQL 17, TLS required | Compute/egress capped until reset; no auto-billing without card | Singapore (AWS `ap-southeast-1`) | Compute auto-suspends after **5 min idle** (~1–2s wake) | [neon.com/docs/introduction/plans](https://neon.com/docs/introduction/plans) |
| **RabbitMQ 4** | **CloudAMQP Little Lemur** | No | Shared vhost, **1M msgs/mo**, **20 concurrent connections**, **100 queues**, **10,000 queued msgs**, **1,000 unacked/conn**, `amqps://` TLS | Rejects/drops excess (`CONNECTION_FORCED` on unacked cap); no auto-billing | AWS/GCP/Azure multi-region (select Singapore/Mumbai if offered) | Unused instance (0 msgs for **2 months**) deleted after email warning; idle queues deleted after **28 days** | [cloudamqp.com/plans](https://www.cloudamqp.com/plans.html) |
| **Attachments (S3)** | **Backblaze B2 Free** | No | **10 GB storage**, Class A/B/C API calls free, egress free up to **3× avg monthly storage** (2,500 Class D/day free) | Restricted/blocked beyond 10 GB without payment method; no surprise charges | US West / US East / EU Central (select nearest available) | Always-free tier, no trial expiry | [backblaze.com/cloud-storage/pricing](https://www.backblaze.com/cloud-storage/pricing) |

### Rejected Alternatives
- **Cloudflare R2:** Rejected because account/bucket setup requires a payment method on file.
- **Render Postgres Free:** Rejected because it expires after 30 days and does not offer permanent free PostgreSQL 17 storage.

### Expected Monthly Cost
**₹0.00 / $0.00** under recruiter-demo usage (~500 sessions/month, natural idle spin-down, no keep-alive pingers).

---

## 3. Architecture Compatibility Audit Findings

1. **Same-Database PostgreSQL Topology (CRITICAL — Verified):**
   - `devpulse-backend` owns schema `public` (Flyway `V1`–`V20`).
   - `devpulse-analytics` owns schema `analytics` (Alembic `0001`–`0003_ordering_handoff`).
   - With `PRIMARY_DATABASE_URL=""` ([config.py](../devpulse-analytics/core/config.py)), [session.py](../devpulse-analytics/db/session.py) reuses the single SQLAlchemy engine (`primary_engine = self.engine`). Both schemas live in the **same Neon database**, preserving Phase 16.22 PostgreSQL advisory-lock coordination for rebuilds and outbox retention.
2. **PostgreSQL Pool Budgets (Verified):**
   - Backend (`free-tier` profile): `DB_POOL_SIZE=5`, `DB_MIN_IDLE=0`, `idle-timeout=60000`, `keepalive-time=0`.
   - Analytics: `DATABASE_POOL_SIZE=2`, `DATABASE_MAX_OVERFLOW=2` (max `4` connections on single engine).
   - Combined max: **9 concurrent connections**, well within Neon's connection limit.
3. **Render `0.0.0.0` & `PORT` Binding (CONFIGURATION GAP):**
   - **Backend ([Dockerfile](../devpulse-backend/Dockerfile)):** Runs `ENTRYPOINT ["java", "-jar", "/app/app.jar"]`. Spring Boot defaults to `8080` and ignores `PORT` unless `SERVER_PORT` is set or `server.port=${PORT:8080}` is configured.
     - *Mitigation (Phase 18B or dashboard):* Set `PORT=8080` (or `SERVER_PORT=10000`) on Render so Render routes to the exact port Spring Boot listens on.
   - **Analytics ([Dockerfile](../devpulse-analytics/Dockerfile#L24)):** Hardcodes `CMD ["uvicorn", "main:app", "--host", "0.0.0.0", "--port", "8000"]` (does not expand `${PORT}`).
     - *Mitigation (Phase 18B or dashboard):* Set `PORT=8000` in Render env vars, **or** override the Render Docker Start Command to `uvicorn main:app --host 0.0.0.0 --port ${PORT:-8000}`.
4. **Alembic TLS Query Param (REQUIRES LIVE CHECK):**
   - [config.py](../devpulse-analytics/core/config.py) rewrites `postgresql+asyncpg://` → `postgresql+psycopg://` for `alembic`.
   - `asyncpg` expects `?ssl=require`; `psycopg` v3 typically expects `?sslmode=require`. When running the one-shot Alembic migration against Neon, verify `sslmode=require` (or test the exact URL before deployment).
5. **Render 512 MB RAM Budget:**
   - Backend: local RSS measured at 392 MB before peak load. Free-tier `JAVA_TOOL_OPTIONS=-Xms96m -Xmx224m -XX:MaxMetaspaceSize=144m -XX:ReservedCodeCacheSize=48m -XX:MaxDirectMemorySize=32m -XX:+UseSerialGC -Xss256k` keeps heap/metaspace/code-cache/direct buffers bounded inside 512 MB. Must be verified live on Render.
   - Analytics: single Uvicorn worker (`--workers 1`) with lightweight FastAPI/asyncpg/aio-pika dependencies fits comfortably under 512 MB.
6. **Health Checks & Scale-to-Zero:**
   - Backend Render Health Check Path: `/actuator/health/liveness` (does not query Neon).
   - Analytics Render Health Check Path: `/health/live` (verified process-only in [health.py](../devpulse-analytics/api/health.py#L10-L12)).
   - *Note:* Dockerfile `HEALTHCHECK` on analytics hits `/health/ready`, which is fine for Docker Compose and ignored by Render's health check path setting.
   - All backend `@Scheduled` tasks are aligned to `360000ms` (6 min > Neon's 5-min auto-suspend) or `3600000ms` (1h) in [application-free-tier.properties](../devpulse-backend/src/main/resources/application-free-tier.properties); outbox uses `AFTER_COMMIT` wakeup so mutations still publish immediately when awake.
7. **RabbitMQ Connections & Sleep/Wake:**
   - Expected usage: `3` connections (`OutboxPublisher`, backend listener, `analytics` consumer), `6` queues, `prefetch=5` (analytics). Fits comfortably inside `20` connections / `100` queues / `1,000` unacked limit.
   - When `analytics` sleeps on Render, CloudAMQP buffers events durably in `devpulse.analytics.queue` (up to 10,000 queued msgs) and drains on wake.
   - *Warning:* CloudAMQP deletes completely unused free instances after 2 months (with email warning) and idle queues after 28 days.
8. **Vercel Rewrites, Cookies, CSRF, and WebSockets:**
   - [vercel.json](../devpulse-frontend/vercel.json) currently has `rewrites: []` (Vercel does not support `$ENV_VAR` substitution in rewrite destinations). Populate the two real Render URLs at deploy time:
     - `/api/:path*` → `https://<backend>.onrender.com/api/:path*` (preserves path)
     - `/analytics/:path*` → `https://<analytics>.onrender.com/:path*` (strips `/analytics` to match FastAPI `prefix="/api/v1/analytics"`)
   - First-party cookie (`devpulse_refresh_token`): `HttpOnly; Secure; SameSite=Lax; Path=/api/v1/auth` via Vercel `/api/*` rewrite.
   - CSRF/Origin filter (`CookieCsrfOriginFilter`) requires `CORS_ALLOWED_ORIGINS` on Render backend to include `https://<your-vercel-app>.vercel.app`.
   - WebSockets connect directly to `VITE_WS_URL=wss://<backend>.onrender.com/ws` with STOMP `Authorization: Bearer <token>` (never query params).
   - Zero `localStorage`/`sessionStorage`/`document.cookie` token storage.
9. **Backblaze B2 S3 Compatibility:**
   - [AttachmentStorageConfig.java](../devpulse-backend/src/main/java/com/devpulse/backend/issue/attachment/config/AttachmentStorageConfig.java) uses AWS SDK v2 with `.endpointOverride(...)`, `.region(Region.of(properties.getRegion()))`, and `.pathStyleAccessEnabled(true)`.
   - Must match `MINIO_ENDPOINT` (`https://s3.<region>.backblazeb2.com`) and `MINIO_REGION` (`<region>`) and pre-create the private bucket if using a bucket-scoped Application Key.
10. **Production Profile Safety:**
    - `SPRING_PROFILES_ACTIVE=prod,free-tier` sets `spring.jpa.hibernate.ddl-auto=validate`, `AUTH_COOKIE_SECURE=true`, and actuator exposure `health,prometheus`. `APP_ENV=production` on analytics enforces `validate_production_config()` rejecting placeholders and `localhost`.

---

## 4. Configuration Gaps & Exact Affected Paths

| Gap | Exact Path | Required Action (Phase 18B) |
| --- | --- | --- |
| Backend port binding ignores `PORT` env var | [Dockerfile](../devpulse-backend/Dockerfile) / [application.properties](../devpulse-backend/src/main/resources/application.properties) | Set `PORT=8080` (or `SERVER_PORT=10000`) on Render, or add `server.port=${PORT:8080}`. |
| Analytics Dockerfile hardcodes `--port 8000` | [Dockerfile](../devpulse-analytics/Dockerfile#L24) | Set `PORT=8000` on Render, or override Start Command to `uvicorn main:app --host 0.0.0.0 --port ${PORT:-8000}`. |
| Vercel rewrites intentionally empty | [vercel.json](../devpulse-frontend/vercel.json) | Populate real Render backend & analytics URLs once services are provisioned. |
| Alembic `psycopg` TLS parameter | [config.py](../devpulse-analytics/core/config.py#L81-L86) | Verify `?sslmode=require` works when running `alembic upgrade head` against Neon. |

---

## 5. Manual Dashboard Steps & Secrets Checklist

Never paste real secrets into chat or commit them to Git. Enter directly in provider dashboards:

1. **Neon:** Create free project (PostgreSQL 17, Singapore). Copy direct/pooled connection string (`sslmode=require` for JDBC/Alembic, `ssl=require` for asyncpg).
2. **CloudAMQP:** Create **Little Lemur** instance (nearest region). Copy host, vhost, username, password, TLS port `5671`, and `amqps://` URL.
3. **Backblaze B2:** Create **private** bucket (no credit card). Create bucket-scoped Application Key. Note endpoint (`https://s3.<region>.backblazeb2.com`), region, key ID, and application key.
4. **Render (Backend Web Service — Free, Docker, Singapore):** Set `SPRING_PROFILES_ACTIVE=prod,free-tier`, `JAVA_TOOL_OPTIONS`, `SPRING_DATASOURCE_*`, `SPRING_RABBITMQ_*`, `MINIO_*`, `JWT_SECRET`, `JWT_ISSUER`, `GITHUB_WEBHOOK_SECRET`, `CORS_ALLOWED_ORIGINS`, `WS_ALLOWED_ORIGINS`, `AUTH_COOKIE_SECURE=true`, `AUTH_COOKIE_SAME_SITE=Lax`, `GITHUB_APP_ENABLED=false`, `PORT=8080`. Health check path: `/actuator/health/liveness`.
5. **Render (Analytics Web Service — Free, Docker, Singapore):** Set `APP_ENV=production`, `DATABASE_URL`, `PRIMARY_DATABASE_URL=""`, `DATABASE_SCHEMA=analytics`, `PRIMARY_DATABASE_SCHEMA=public`, `DATABASE_POOL_SIZE=2`, `DATABASE_MAX_OVERFLOW=2`, `RABBITMQ_URL`, `RABBITMQ_PREFETCH_COUNT=5`, `JWT_SECRET` (same as backend), `JWT_ISSUER`, `ANALYTICS_ADMIN_API_KEY`, `BACKEND_AUTH_VERIFY_URL=https://<backend>.onrender.com/api/v1/workspaces`, `CORS_ALLOWED_ORIGINS`, `PORT=8000`. Health check path: `/health/live`.
6. **Vercel Hobby (Root: `devpulse-frontend`):** Populate `rewrites` in `devpulse-frontend/vercel.json`, set `VITE_API_BASE_URL=`, `VITE_ANALYTICS_BASE_URL=/analytics`, `VITE_WS_URL=wss://<backend>.onrender.com/ws`. Do **not** alter any existing portfolio project.

---

## 6. Recommended Deployment Sequence

1. Provision Neon (PG 17), CloudAMQP Little Lemur, and Backblaze B2 private bucket.
2. Run Alembic `upgrade head` once locally against Neon (`DATABASE_SCHEMA=analytics`).
3. Deploy `devpulse-backend` on Render (Flyway `V1`–`V20` runs automatically on startup).
4. Deploy `devpulse-analytics` on Render (verify `/health/live` and `/health`).
5. Populate `devpulse-frontend/vercel.json` with real Render URLs and deploy `devpulse-frontend` on Vercel Hobby.
6. Update `CORS_ALLOWED_ORIGINS` and `WS_ALLOWED_ORIGINS` on Render to the final `https://<app>.vercel.app` origin.
7. Run live browser verification (Safari + Chrome Incognito): login → API → analytics → refresh → logout, cookie attributes, CSRF 403 check, direct `wss://` STOMP updates, and Neon/Render idle sleep observation.

---

## 7. Rollback & Data Preservation

- Local Docker Compose stack, QA databases, and volumes remain completely untouched.
- Free-tier cloud resources are isolated from any existing portfolio deployment on Vercel.
- If any cloud service fails or hits quota, disable/delete only the newly provisioned DevPulse cloud service; zero payment charges can occur because no payment method is attached.
