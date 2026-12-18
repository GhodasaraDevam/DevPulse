from pathlib import Path
from uuid import uuid4

import pytest
from fastapi.testclient import TestClient

from core.config import Settings
from core.logging import normalize_request_id, request_id_var
from core.security import BackendHttpWorkspaceAccessVerifier
from main import create_app


def test_production_and_migration_config_reject_example_placeholders_without_leaking_secrets() -> None:
    sentinel_jwt = "replace-with-a-random-secret-at-least-32-bytes-long"
    sentinel_admin = "replace-with-strong-analytics-admin-key"

    bad_app_settings = Settings(
        app_env="production",
        database_url="postgresql+asyncpg://prod:replace_with_strong_pg_password@postgres:5432/devpulse",
        rabbitmq_url="amqp://prod:replace_with_strong_rmq_password@rabbitmq:5672/",
        jwt_secret=sentinel_jwt,
        backend_auth_verify_url="http://backend:8080/api/v1/workspaces",
        analytics_admin_api_key=sentinel_admin,
        rabbitmq_consumer_enabled=True,
    )
    with pytest.raises(ValueError) as exc_info:
        bad_app_settings.validate_production_config()

    msg = str(exc_info.value)
    assert "DATABASE_URL" in msg
    assert "RABBITMQ_URL" in msg
    assert "JWT_SECRET" in msg
    assert "ANALYTICS_ADMIN_API_KEY" in msg
    assert sentinel_jwt not in msg
    assert sentinel_admin not in msg
    assert "replace_with_strong_pg_password" not in msg

    # One-shot migration validation only requires DB settings (not JWT/RMQ/Admin key)
    valid_mig_settings = Settings(
        app_env="production",
        database_url="postgresql+asyncpg://prod_user:StrongDbPass!2026@postgres:5432/devpulse",
        primary_database_url="",
        jwt_secret="",
        analytics_admin_api_key="",
        rabbitmq_url="",
    )
    valid_mig_settings.validate_migration_config()

    bad_mig_settings = Settings(
        app_env="production",
        database_url="postgresql+asyncpg://prod_user:replace_with_strong_pg_password@postgres:5432/devpulse",
    )
    with pytest.raises(ValueError, match="DATABASE_URL"):
        bad_mig_settings.validate_migration_config()


def test_request_id_normalization_and_middleware_and_metrics(tmp_path: Path) -> None:
    db_file = tmp_path / "phase17_analytics.db"
    settings = Settings(
        app_env="test",
        database_url=f"sqlite+aiosqlite:///{db_file}",
        rabbitmq_consumer_enabled=False,
        jwt_secret="test-jwt-secret-key-at-least-32-bytes-long",
    )
    app = create_app(settings=settings)
    with TestClient(app) as client:
        # Missing X-Request-Id -> generated
        r1 = client.get("/health/live")
        assert r1.status_code == 200
        assert r1.headers.get("X-Request-Id")

        # Valid X-Request-Id -> echoed
        r2 = client.get("/health/live", headers={"X-Request-Id": "trace-abc_123.xyz"})
        assert r2.status_code == 200
        assert r2.headers.get("X-Request-Id") == "trace-abc_123.xyz"

        # Invalid / CRLF / oversized X-Request-Id -> replaced
        r3 = client.get("/health/live", headers={"X-Request-Id": "bad id with spaces"})
        assert r3.headers.get("X-Request-Id") != "bad id with spaces"

        oversized = "x" * 65
        r4 = client.get("/health/live", headers={"X-Request-Id": oversized})
        assert r4.headers.get("X-Request-Id") != oversized
        assert len(r4.headers.get("X-Request-Id", "")) <= 64

        # Prometheus metrics endpoint works
        m = client.get("/metrics")
        assert m.status_code == 200
        assert "devpulse_analytics_" in m.text or "text/plain" in m.headers.get("content-type", "")


def test_normalize_request_id_helper() -> None:
    assert normalize_request_id("valid-id_1.0") == "valid-id_1.0"
    assert normalize_request_id("bad\nid") != "bad\nid"
    assert normalize_request_id("x" * 65) != "x" * 65
    assert len(normalize_request_id(None)) == 32
    # Keep import used
    assert BackendHttpWorkspaceAccessVerifier is not None
    assert uuid4() is not None


def test_unhandled_exception_returns_500_with_request_id_and_resets_contextvar(tmp_path: Path) -> None:
    db_file = tmp_path / "phase17_boom.db"
    settings = Settings(
        app_env="test",
        database_url=f"sqlite+aiosqlite:///{db_file}",
        rabbitmq_consumer_enabled=False,
        jwt_secret="test-jwt-secret-key-at-least-32-bytes-long",
    )
    app = create_app(settings=settings)

    @app.get("/__test_boom")
    async def boom() -> None:
        raise RuntimeError("simulated unhandled error")

    with TestClient(app, raise_server_exceptions=False) as client:
        res = client.get("/__test_boom", headers={"X-Request-Id": "req-boom-500"})
        assert res.status_code == 500
        assert res.headers.get("X-Request-Id") == "req-boom-500"
        assert request_id_var.get() == ""

        res_bad = client.get("/__test_boom", headers={"X-Request-Id": "invalid id spaces"})
        assert res_bad.status_code == 500
        assert res_bad.headers.get("X-Request-Id") != "invalid id spaces"
        assert len(res_bad.headers.get("X-Request-Id", "")) == 32
        assert request_id_var.get() == ""
