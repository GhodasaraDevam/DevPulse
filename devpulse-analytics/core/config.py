from functools import lru_cache
from typing import Literal
from urllib.parse import parse_qsl, urlencode, urlsplit, urlunsplit

from pydantic import Field
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    model_config = SettingsConfigDict(
        env_file=".env",
        env_file_encoding="utf-8",
        extra="ignore",
    )

    # Application
    app_name: str = "devpulse-analytics"
    app_env: Literal["local", "test", "production"] = "local"
    app_host: str = "0.0.0.0"
    app_port: int = 8000
    log_level: str = "INFO"

    # PostgreSQL
    database_url: str = (
        "postgresql+asyncpg://devpulse_user:devpulse_dev_password@localhost:5433/devpulse"
    )
    primary_database_url: str = ""
    database_schema: str = "analytics"
    primary_database_schema: str = "public"
    database_pool_size: int = Field(default=10, ge=1)
    database_max_overflow: int = Field(default=10, ge=0)

    # RabbitMQ
    rabbitmq_url: str = "amqp://devpulse_user:devpulse_rabbit_password@localhost:5672/"
    rabbitmq_exchange: str = "devpulse.domain.events"
    rabbitmq_queue: str = "devpulse.analytics.queue"
    rabbitmq_routing_keys: str = (
        "devpulse.workspace.*,devpulse.project.*,devpulse.issue.*,devpulse.sprint.*,devpulse.defect.*"
    )
    rabbitmq_dlx: str = "devpulse.analytics.dlx"
    rabbitmq_dlq: str = "devpulse.analytics.dlq"
    rabbitmq_dlq_routing_key: str = "devpulse.analytics.dead-letter"
    rabbitmq_prefetch_count: int = Field(default=20, ge=1, le=500)
    rabbitmq_consumer_enabled: bool = True
    rabbitmq_max_retries: int = Field(default=3, ge=0, le=20)
    rabbitmq_retry_backoff_seconds: float = Field(default=0.5, ge=0.0, le=60.0)
    rabbitmq_shutdown_timeout_seconds: float = Field(default=10.0, gt=0.0, le=300.0)

    # Security / Auth
    jwt_secret: str = ""
    jwt_issuer: str = "devpulse-backend"
    backend_auth_verify_url: str = ""
    backend_auth_timeout_seconds: float = Field(default=3.0, ge=0.5, le=30.0)
    analytics_admin_api_key: str = ""
    cors_allowed_origins: str = ""

    # Rebuild & Reconciliation
    rebuild_default_batch_size: int = Field(default=500, ge=1, le=5000)
    reconciliation_default_batch_size: int = Field(default=500, ge=1, le=5000)
    reconciliation_max_mismatches: int = Field(default=100, ge=1, le=1000)
    reconciliation_max_scan_rows: int = Field(default=5000, ge=1, le=100000)

    # Analytics thresholds (hours)
    bottleneck_default_hours_threshold: float = Field(default=48.0, gt=0.0)
    bottleneck_in_progress_hours_threshold: float = Field(default=48.0, gt=0.0)
    bottleneck_in_review_hours_threshold: float = Field(default=24.0, gt=0.0)
    bottleneck_todo_hours_threshold: float = Field(default=72.0, gt=0.0)

    @property
    def routing_keys_list(self) -> list[str]:
        return [k.strip() for k in self.rabbitmq_routing_keys.split(",") if k.strip()]

    @property
    def cors_allowed_origins_list(self) -> list[str]:
        return [o.strip() for o in self.cors_allowed_origins.split(",") if o.strip()]

    @property
    def resolved_primary_database_url(self) -> str:
        return self.primary_database_url.strip() or self.database_url

    @property
    def sync_database_url(self) -> str:
        url = self.database_url
        if url.startswith("sqlite+aiosqlite://"):
            return url.replace("sqlite+aiosqlite://", "sqlite://", 1)
        if not url.startswith("postgresql+asyncpg://"):
            return url

        parts = urlsplit(url)
        query_items = parse_qsl(parts.query, keep_blank_values=True)
        has_sslmode = any(key.lower() == "sslmode" for key, _ in query_items)
        mapped_items: list[tuple[str, str]] = []
        for key, value in query_items:
            if key.lower() == "ssl" and not has_sslmode:
                mapped_items.append(("sslmode", value))
            else:
                mapped_items.append((key, value))

        return urlunsplit((
            "postgresql+psycopg",
            parts.netloc,
            parts.path,
            urlencode(mapped_items),
            parts.fragment,
        ))

    @staticmethod
    def _contains_placeholder_or_dev_secret(value: str) -> bool:
        lower = value.strip().lower()
        markers = (
            "replace-with-",
            "replace_with_",
            "change-me",
            "devpulse-local-dev-jwt-secret",
            "devpulse_dev_password",
            "devpulse_rabbit_password",
        )
        return any(marker in lower for marker in markers)

    def validate_migration_config(self) -> None:
        """Validate minimal database settings required for one-shot Alembic migrations in production."""
        if self.app_env != "production":
            return

        errors: list[str] = []
        db_url = self.database_url.strip()
        if not db_url or "@localhost:5433/" in db_url or self._contains_placeholder_or_dev_secret(db_url):
            errors.append(
                "DATABASE_URL must be explicitly set to a production PostgreSQL connection string without placeholders"
            )

        primary_url = self.primary_database_url.strip()
        if primary_url and ("@localhost:5433/" in primary_url or self._contains_placeholder_or_dev_secret(primary_url)):
            errors.append(
                "PRIMARY_DATABASE_URL must not use development credentials, placeholders, or localhost:5433"
            )

        if errors:
            raise ValueError(
                "Invalid production migration configuration for devpulse-analytics: " + "; ".join(errors)
            )

    def validate_production_config(self) -> None:
        """Fail fast at startup when app_env == 'production' and required secrets/URLs are missing or placeholders."""
        if self.app_env != "production":
            return

        errors: list[str] = []
        try:
            self.validate_migration_config()
        except ValueError as exc:
            errors.append(str(exc).replace("Invalid production migration configuration for devpulse-analytics: ", ""))

        if self.rabbitmq_consumer_enabled:
            rmq_url = self.rabbitmq_url.strip()
            if not rmq_url or "@localhost:5672/" in rmq_url or self._contains_placeholder_or_dev_secret(rmq_url):
                errors.append(
                    "RABBITMQ_URL must be explicitly set to a production RabbitMQ connection string without placeholders"
                )

        jwt_val = self.jwt_secret.strip()
        if len(jwt_val.encode("utf-8")) < 32 or self._contains_placeholder_or_dev_secret(jwt_val):
            errors.append("JWT_SECRET must be at least 32 bytes and not a development or example placeholder")

        if not self.backend_auth_verify_url.strip():
            errors.append("BACKEND_AUTH_VERIFY_URL must be configured in production")

        admin_key = self.analytics_admin_api_key.strip()
        if len(admin_key.encode("utf-8")) < 16 or self._contains_placeholder_or_dev_secret(admin_key):
            errors.append(
                "ANALYTICS_ADMIN_API_KEY must be at least 16 bytes and not a development or example placeholder"
            )

        if errors:
            raise ValueError(
                "Invalid production configuration for devpulse-analytics: " + "; ".join(errors)
            )

    def status_bottleneck_threshold_hours(self, status: str) -> float:
        mapping = {
            "IN_PROGRESS": self.bottleneck_in_progress_hours_threshold,
            "IN_REVIEW": self.bottleneck_in_review_hours_threshold,
            "TODO": self.bottleneck_todo_hours_threshold,
        }
        return mapping.get(status, self.bottleneck_default_hours_threshold)


@lru_cache
def get_settings() -> Settings:
    return Settings()
