from collections.abc import AsyncIterator
from contextlib import asynccontextmanager
import logging

from fastapi import FastAPI

from api.health import router as health_router
from api.v1.analytics import router as analytics_v1_router
from consumers.rabbitmq_consumer import RabbitMQAnalyticsConsumer
from core.config import Settings, get_settings
from core.logging import configure_logging
from db.session import DatabaseManager, set_db_manager

logger = logging.getLogger(__name__)


def create_app(
    settings: Settings | None = None,
    db_manager: DatabaseManager | None = None,
) -> FastAPI:
    resolved_settings = settings or get_settings()
    configure_logging(resolved_settings.log_level)

    @asynccontextmanager
    async def lifespan(app: FastAPI) -> AsyncIterator[None]:
        manager = db_manager or DatabaseManager(resolved_settings)
        set_db_manager(manager)
        app.state.db_manager = manager

        consumer = RabbitMQAnalyticsConsumer(resolved_settings, manager)
        app.state.consumer = consumer

        if resolved_settings.rabbitmq_consumer_enabled:
            try:
                await consumer.start()
            except Exception as exc:
                consumer.state.last_error = str(exc)
                logger.error("Failed to start RabbitMQ consumer on startup: %s", exc)

        try:
            yield
        finally:
            await consumer.stop()
            await manager.dispose()
            set_db_manager(None)

    app = FastAPI(
        title="DevPulse Analytics Service",
        version="0.1.0",
        lifespan=lifespan,
    )
    app.state.settings = resolved_settings
    app.include_router(health_router)
    app.include_router(analytics_v1_router)
    return app


app = create_app()
