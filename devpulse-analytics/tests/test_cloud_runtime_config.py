from urllib.parse import parse_qs, urlsplit

import pytest

from core.config import Settings
from server import DEFAULT_PORT, resolve_port


def test_resolve_port_defaults_and_overrides(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.delenv("PORT", raising=False)
    assert resolve_port() == DEFAULT_PORT == 8000
    assert resolve_port("") == 8000
    assert resolve_port("   ") == 8000

    monkeypatch.setenv("PORT", "10000")
    assert resolve_port() == 10000
    assert resolve_port(" 9090 ") == 9090


@pytest.mark.parametrize("bad_port", ["abc", "0", "-1", "65536"])
def test_resolve_port_rejects_invalid_values(bad_port: str) -> None:
    with pytest.raises(ValueError, match="Invalid PORT value"):
        resolve_port(bad_port)


def test_sync_database_url_maps_asyncpg_ssl_to_psycopg_sslmode_preserving_params() -> None:
    settings = Settings(
        app_env="test",
        database_url=(
            "postgresql+asyncpg://demo_user:demo_pass@db.example.neon.tech/neondb"
            "?ssl=require&channel_binding=require"
        ),
    )

    sync_url = settings.sync_database_url
    parsed = urlsplit(sync_url)
    query = parse_qs(parsed.query)

    assert parsed.scheme == "postgresql+psycopg"
    assert parsed.netloc == "demo_user:demo_pass@db.example.neon.tech"
    assert parsed.path == "/neondb"
    assert "ssl" not in query
    assert query["sslmode"] == ["require"]
    assert query["channel_binding"] == ["require"]


def test_sync_database_url_preserves_explicit_sslmode_without_overwriting() -> None:
    settings = Settings(
        app_env="test",
        database_url=(
            "postgresql+asyncpg://demo_user:demo_pass@db.example.neon.tech/neondb"
            "?sslmode=verify-full&application_name=devpulse-analytics"
        ),
    )

    parsed = urlsplit(settings.sync_database_url)
    query = parse_qs(parsed.query)

    assert parsed.scheme == "postgresql+psycopg"
    assert query["sslmode"] == ["verify-full"]
    assert query["application_name"] == ["devpulse-analytics"]


def test_sync_database_url_converts_sqlite_aiosqlite() -> None:
    settings = Settings(app_env="test", database_url="sqlite+aiosqlite:///:memory:")
    assert settings.sync_database_url == "sqlite:///:memory:"
