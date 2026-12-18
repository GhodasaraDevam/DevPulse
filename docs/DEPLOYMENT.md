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
