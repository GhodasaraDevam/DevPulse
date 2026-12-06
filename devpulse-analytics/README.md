# DevPulse Analytics Service

Python + FastAPI analytics service for DevPulse (Phase 15). Consumes domain events from RabbitMQ (`devpulse.domain.events` -> `devpulse.analytics.queue`), stores projections in a dedicated PostgreSQL `analytics` schema, and exposes secured REST endpoints under `/api/v1/analytics`.

## Local Setup

```bash
cd /Users/Devam/DevPulse/devpulse-analytics
python3 -m venv .venv
.venv/bin/pip install -e ".[dev]"
cp .env.example .env
# Edit .env with your local JWT_SECRET matching devpulse-backend (min 32 bytes)
```

## Database Migrations

```bash
.venv/bin/alembic upgrade head
```

## Running the Service

```bash
.venv/bin/uvicorn main:app --host 0.0.0.0 --port 8000 --reload
```

## Health Check

```bash
curl http://localhost:8000/health
```

## Running Tests

```bash
.venv/bin/pytest -v
```
