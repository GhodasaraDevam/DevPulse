from datetime import datetime, timedelta, timezone
from pathlib import Path
from uuid import UUID, uuid4

import jwt
import pytest

from core.config import Settings
from db.base import Base
from db.session import DatabaseManager


@pytest.fixture
def test_settings(tmp_path: Path) -> Settings:
    db_file = tmp_path / "test_analytics.db"
    return Settings(
        app_env="test",
        database_url=f"sqlite+aiosqlite:///{db_file}",
        database_schema="analytics",
        rabbitmq_consumer_enabled=False,
        rabbitmq_max_retries=2,
        rabbitmq_retry_backoff_seconds=0.0,
        jwt_secret="devpulse-test-jwt-secret-key-at-least-32-bytes",
        jwt_issuer="devpulse-backend",
    )


@pytest.fixture
async def db_manager(test_settings: Settings) -> DatabaseManager:
    manager = DatabaseManager(test_settings)
    async with manager.engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    try:
        yield manager
    finally:
        await manager.dispose()


def make_jwt_token(
    user_id: UUID | None = None,
    secret: str = "devpulse-test-jwt-secret-key-at-least-32-bytes",
    issuer: str = "devpulse-backend",
    expires_delta: timedelta = timedelta(minutes=15),
) -> str:
    now = datetime.now(timezone.utc)
    payload = {
        "sub": str(user_id or uuid4()),
        "iss": issuer,
        "iat": now,
        "exp": now + expires_delta,
        "email": "user@example.com",
    }
    return jwt.encode(payload, secret, algorithm="HS256")
