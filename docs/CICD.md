# DevPulse CI/CD & Release Verification

DevPulse uses a single unified GitHub Actions workflow at [`.github/workflows/ci.yml`](../.github/workflows/ci.yml) to verify all three services (`devpulse-backend`, `devpulse-frontend`, `devpulse-analytics`), clean-database migrations, production container builds, and security/dependency hygiene.

---

## 1. Workflow Triggers & Concurrency

- **Pull requests targeting `main`**
- **Pushes to `main`**
- **Manual dispatch** (`workflow_dispatch`)
- **Concurrency:** `group: ${{ github.workflow }}-${{ github.ref }}` with `cancel-in-progress: true`, cancelling superseded runs on the same branch or PR.
- **Permissions:** Least-privilege `contents: read` at the workflow level. No repository secrets are required or exposed to untrusted fork pull requests.

---

## 2. Parallel Job Architecture

All six jobs run independently in parallel on `ubuntu-latest` with explicit `timeout-minutes`:

| Job | Timeout | Purpose |
| --- | --- | --- |
| `backend-test` | 25m | Java 21 (Temurin) + Maven `./mvnw test -B` against isolated `postgres:17`, `rabbitmq:4-management`, and ephemeral `cgr.dev/chainguard/minio:latest`. Uploads Surefire reports. |
| `frontend-test` | 10m | Node 22 + `npm ci`, `npm test` (Vitest), `npm run lint` (ESLint), and `npm run build` (`tsc -b && vite build`). |
| `analytics-test` | 15m | Python 3.12 + `pip install -r requirements.txt`, Alembic `upgrade head`, and `pytest -v` against two isolated `postgres:17` instances (`PG_URL`, `PG2_URL`) and `rabbitmq:4-management`. Uploads JUnit XML. |
| `migration-verification` | 15m | Clean-database Flyway (`public` schema) and Alembic (`analytics` schema) migration + schema ownership verification on `postgres:17`. |
| `container-build` | 20m | Validates `docker-compose.prod.yml` with `.env.prod.example`, verifies `devpulse-analytics/Dockerfile` does not run Alembic at startup, and builds all 3 production images with BuildKit (`push: false`). |
| `security-and-consistency` | 15m | Runs `actionlint`, `gitleaks` (redacted), `npm audit --audit-level=high`, `pip-audit`, and Trivy filesystem scan (`HIGH,CRITICAL`, `ignore-unfixed: true`). |

---

## 3. Test Infrastructure & Isolation

- CI never connects to any shared or persistent development/production database, queue, or bucket.
- Each job provisions ephemeral GitHub Actions service containers (`postgres:17`, `rabbitmq:4-management`) or an ephemeral `minio` container cleaned up in `if: always()`.
- `analytics-test` provisions two separate PostgreSQL 17 service containers (`5432` and `5433`) so Phase 16.22V cross-server/database topology enforcement tests execute against real PostgreSQL instances rather than skipping.

---

## 4. Security Scanning & Thresholds

- **Secret Scanning:** Gitleaks scans git history and working tree with `--redact` so secret values are never printed in CI logs.
- **Dependency Vulnerabilities:**
  - `npm audit --audit-level=high` fails on `high` or `critical` advisories in `devpulse-frontend`.
  - `pip-audit -r requirements.txt` checks `devpulse-analytics` pinned dependencies.
  - `aquasecurity/trivy-action` (`scan-type: fs`, `severity: HIGH,CRITICAL`, `ignore-unfixed: true`) covers Maven, npm, and Python lockfiles/manifests without requiring an external NVD API key.
  - Informational/low/medium advisories do not break the build by default to avoid noisy false-positive churn.
- **Workflow Linting:** `actionlint` (`v1.7.12`, SHA256-verified release binary) validates `.github/workflows/ci.yml` syntax, expressions, and runner/service configuration.

---

## 5. Supply-Chain Pinning & Dependency Updates

- **Immutable GitHub Action SHA Pinning:** Every third-party `uses:` reference in `.github/workflows/ci.yml` is pinned to a verified 40-character commit SHA with an inline version comment (e.g., `# v4`), preventing upstream tag mutation.
- **Container & Binary Pinning:**
  - `actionlint` (`v1.7.12`) and `gitleaks` (`v8.25.0`) are downloaded from official GitHub Releases and verified against their published SHA256 checksums before execution.
  - Every CI service and helper container in `.github/workflows/ci.yml` is pinned to a verified multi-architecture (`linux/amd64` + `linux/arm64`) manifest-list digest with zero `:latest` references:
    - **PostgreSQL 17:** `postgres:17.12@sha256:2c8b5bd9fc09bfde001dd6a6f7cd19294a20be098d555b64c945a1de8a233a49` (verified via Docker Hub v2 API `library/postgres/tags/17.12`).
    - **RabbitMQ 4:** `rabbitmq:4.4.2-management@sha256:55a4d0c7057da93a9888eaba861745a673c863b6fd161e2bb01f0de4802c1df5` (verified via Docker Hub v2 API `library/rabbitmq/tags`).
    - **MinIO:** `cgr.dev/chainguard/minio@sha256:2ef0154c31a4a98c80a338a39776e8797c13068bcfd9313fa77b8de95584fae5` (verified via Chainguard OCI Registry v2 manifest index `cgr.dev/v2/chainguard/minio/manifests/latest`, preserving `server /data --console-address ":9001"` and `mc ready local`).
  - **Production Compose & Dockerfiles:** `docker-compose.prod.yml` and all three production Dockerfiles (`devpulse-backend/Dockerfile`, `devpulse-frontend/Dockerfile`, `devpulse-analytics/Dockerfile`) also pin verified multi-arch (`linux/amd64` + `linux/arm64`) digests. (`docker-compose.yml` for local development remains on `postgres:17`, `rabbitmq:4-management`, and `cgr.dev/chainguard/minio:latest`.)
  - **Residual limitation:** Live GitHub-hosted pull/execution of the pinned CI workflow and production Dockerfiles has not been triggered remotely yet.
- **Updating & Verifying Future Pins:**
  1. Resolve the target release tag's commit SHA from the upstream repository:
     `git ls-remote https://github.com/<owner>/<repo>.git refs/tags/<tag> refs/tags/<tag>^{}`
     (use the dereferenced `^{}` SHA when present).
  2. For release binaries, verify the tarball SHA256 against the upstream `checksums.txt` before updating `.github/workflows/ci.yml`.
  3. For container images, verify the multi-arch manifest-list digest (`linux/amd64` and `linux/arm64`) via `docker buildx imagetools inspect <image>:<tag>` or the registry v2 API before updating `<image>:<tag>@sha256:<digest>`.

---

## 6. Container Image Build Behavior

- `container-build` validates `docker-compose.prod.yml` against `.env.prod.example` (`docker compose ... config -q`) without requiring real production secrets.
- Images are built via Docker Buildx with GitHub Actions cache (`type=gha`) and `push: false` / `load: false`.
- Production images are **not** pushed to a container registry, and no automated deployment job exists yet.

---

## 7. Secrets Policy & Release Readiness

- **Secrets Policy:** Never commit `.env`, `.env.prod`, private keys, or credentials. Never upload environment files as workflow artifacts.
- **Release Readiness Requirements before tagging/deploying:**
  1. All 6 jobs in `DevPulse CI` pass on `main`.
  2. `.env.prod` is populated from `.env.prod.example` with non-placeholder production secrets (`JWT_SECRET` >= 32 bytes, DB/RabbitMQ/MinIO credentials, `GITHUB_WEBHOOK_SECRET`, `ANALYTICS_ADMIN_API_KEY`).
  3. Deployment runs `docker compose --env-file .env.prod -f docker-compose.prod.yml up -d --build` (which runs `analytics-migrate` one-shot before `analytics` starts).
