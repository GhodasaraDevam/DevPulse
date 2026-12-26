import asyncio
from collections.abc import AsyncIterator
from contextlib import asynccontextmanager
import logging

from fastapi import FastAPI, Request
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import JSONResponse
from starlette.types import ASGIApp, Message, Receive, Scope, Send

from api.health import router as health_router
from api.v1.analytics import router as analytics_v1_router
from api.v1.operations import router as analytics_operations_router
from api.v1.qa_analytics import router as qa_analytics_v1_router
from consumers.rabbitmq_consumer import RabbitMQAnalyticsConsumer
from core.config import Settings, get_settings
from core.logging import configure_logging, normalize_request_id, request_id_var
from core.metrics import AnalyticsMetrics
from db.session import DatabaseManager, set_db_manager
from events.processor import DomainEventProcessor
from services.rebuild_service import AnalyticsRebuildService
from services.reconciliation_service import AnalyticsReconciliationService

logger = logging.getLogger(__name__)


def create_app(
    settings: Settings | None = None,
    db_manager: DatabaseManager | None = None,
) -> FastAPI:
    resolved_settings = settings or get_settings()
    resolved_settings.validate_production_config()
    configure_logging(resolved_settings.log_level)

    metrics = AnalyticsMetrics()
    cutover_lock = asyncio.Lock()

    @asynccontextmanager
    async def lifespan(app: FastAPI) -> AsyncIterator[None]:
        manager = db_manager or DatabaseManager(resolved_settings)
        set_db_manager(manager)
        app.state.db_manager = manager

        processor = DomainEventProcessor(cutover_lock=cutover_lock)
        consumer = RabbitMQAnalyticsConsumer(
            resolved_settings,
            manager,
            processor=processor,
            metrics=metrics,
        )
        app.state.consumer = consumer
        app.state.rebuild_service = AnalyticsRebuildService(
            resolved_settings,
            manager,
            cutover_lock=cutover_lock,
            metrics=metrics,
        )
        app.state.reconciliation_service = AnalyticsReconciliationService(
            resolved_settings,
            manager,
            metrics=metrics,
        )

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
    if resolved_settings.cors_allowed_origins_list:
        app.add_middleware(
            CORSMiddleware,
            allow_origins=resolved_settings.cors_allowed_origins_list,
            allow_credentials=False,
            allow_methods=["GET", "POST", "OPTIONS"],
            allow_headers=["Authorization", "Content-Type", "Accept", "X-Request-Id"],
            max_age=3600,
        )
    app.state.settings = resolved_settings
    app.state.metrics = metrics
    app.state.cutover_lock = cutover_lock
    if settings is not None:
        app.dependency_overrides[get_settings] = lambda: resolved_settings
    app.include_router(health_router)
    app.include_router(analytics_v1_router)
    app.include_router(analytics_operations_router)
    app.include_router(qa_analytics_v1_router)

    @app.exception_handler(Exception)
    async def unhandled_exception_handler(_request: Request, exc: Exception) -> JSONResponse:
        logger.exception("Unhandled exception in analytics request: %s", exc)
        return JSONResponse(status_code=500, content={"detail": "Internal server error"})

    class RequestCorrelationASGIMiddleware:
        def __init__(self, inner_app: ASGIApp) -> None:
            self.inner_app = inner_app

        async def __call__(self, scope: Scope, receive: Receive, send: Send) -> None:
            if scope["type"] != "http":
                await self.inner_app(scope, receive, send)
                return

            raw_req_id: str | None = None
            for name, val in scope.get("headers", ()):
                if name.lower() == b"x-request-id":
                    raw_req_id = val.decode("latin-1")
                    break

            req_id = normalize_request_id(raw_req_id)
            token = request_id_var.set(req_id)

            async def send_with_request_id(message: Message) -> None:
                if message["type"] == "http.response.start":
                    headers = [
                        (k, v)
                        for k, v in message.get("headers", ())
                        if k.lower() != b"x-request-id"
                    ]
                    headers.append((b"x-request-id", req_id.encode("ascii")))
                    message["headers"] = headers
                await send(message)

            try:
                await self.inner_app(scope, receive, send_with_request_id)
            except Exception as exc:
                logger.exception("Unhandled exception in analytics request: %s", exc)
                err_resp = JSONResponse(
                    status_code=500,
                    content={"detail": "Internal server error"},
                )
                await err_resp(scope, receive, send_with_request_id)
            finally:
                request_id_var.reset(token)

    app.add_middleware(RequestCorrelationASGIMiddleware)
    return app


app = create_app()
