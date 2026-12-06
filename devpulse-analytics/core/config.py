from functools import lru_cache
from typing import Literal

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
    database_schema: str = "analytics"
    database_pool_size: int = Field(default=10, ge=1)
    database_max_overflow: int = Field(default=10, ge=0)

    # RabbitMQ
    rabbitmq_url: str = "amqp://devpulse_user:devpulse_rabbit_password@localhost:5672/"
    rabbitmq_exchange: str = "devpulse.domain.events"
    rabbitmq_queue: str = "devpulse.analytics.queue"
    rabbitmq_routing_keys: str = (
        "devpulse.workspace.*,devpulse.project.*,devpulse.issue.*,devpulse.sprint.*"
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

    # Analytics thresholds (hours)
    bottleneck_default_hours_threshold: float = Field(default=48.0, gt=0.0)
    bottleneck_in_progress_hours_threshold: float = Field(default=48.0, gt=0.0)
    bottleneck_in_review_hours_threshold: float = Field(default=24.0, gt=0.0)
    bottleneck_todo_hours_threshold: float = Field(default=72.0, gt=0.0)

    @property
    def routing_keys_list(self) -> list[str]:
        return [k.strip() for k in self.rabbitmq_routing_keys.split(",") if k.strip()]

    @property
    def sync_database_url(self) -> str:
        if self.database_url.startswith("postgresql+asyncpg://"):
            return self.database_url.replace("postgresql+asyncpg://", "postgresql+psycopg://", 1)
        if self.database_url.startswith("sqlite+aiosqlite://"):
            return self.database_url.replace("sqlite+aiosqlite://", "sqlite://", 1)
        return self.database_url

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
