from fastapi import APIRouter, Request, status
from fastapi.responses import JSONResponse, PlainTextResponse

from core.metrics import AnalyticsMetrics
from db.session import get_db_manager

router = APIRouter(tags=["health"])


@router.get("/health/live")
async def liveness_check() -> JSONResponse:
    return JSONResponse(status_code=status.HTTP_200_OK, content={"status": "alive"})


@router.get("/health/ready")
async def readiness_check(request: Request) -> JSONResponse:
    db_manager = getattr(request.app.state, "db_manager", None) or get_db_manager()
    analytics_db_ok = await db_manager.check_health()

    consumer = getattr(request.app.state, "consumer", None)
    if consumer is not None:
        consumer_ok = (not consumer.state.enabled) or (
            consumer.state.connected and consumer.state.consuming
        )
    else:
        consumer_ok = True

    ready = analytics_db_ok and consumer_ok
    return JSONResponse(
        status_code=status.HTTP_200_OK if ready else status.HTTP_503_SERVICE_UNAVAILABLE,
        content={
            "status": "ready" if ready else "not_ready",
            "database": "up" if analytics_db_ok else "down",
            "consumer_ready": consumer_ok,
        },
    )


@router.get("/health")
async def health_check(request: Request) -> JSONResponse:
    db_manager = getattr(request.app.state, "db_manager", None) or get_db_manager()
    analytics_db_ok = await db_manager.check_health()
    primary_db_ok = await db_manager.check_primary_health()

    consumer = getattr(request.app.state, "consumer", None)
    if consumer is not None:
        consumer_state = consumer.state.to_dict()
        rabbitmq_connected = consumer.state.connected if consumer.state.enabled else None
        consumer_ok = (not consumer.state.enabled) or (
            consumer.state.connected and consumer.state.consuming
        )
    else:
        consumer_state = {"enabled": False, "connected": False, "consuming": False}
        rabbitmq_connected = None
        consumer_ok = True

    rebuild_info: dict[str, object] = {"latest_run": None}
    rebuild_service = getattr(request.app.state, "rebuild_service", None)
    if rebuild_service is not None and analytics_db_ok:
        try:
            latest = await rebuild_service.get_latest_run()
            if latest is not None:
                rebuild_info["latest_run"] = {
                    "id": str(latest.id),
                    "status": latest.status,
                    "workspace_id": str(latest.workspace_id) if latest.workspace_id else None,
                    "started_at": latest.started_at.isoformat(),
                    "completed_at": latest.completed_at.isoformat() if latest.completed_at else None,
                }
        except Exception:
            pass

    reconciliation_info: dict[str, object] = {"latest_run": None}
    reconciliation_service = getattr(request.app.state, "reconciliation_service", None)
    if reconciliation_service is not None and analytics_db_ok:
        try:
            latest_rec = await reconciliation_service.get_latest_run()
            if latest_rec is not None:
                reconciliation_info["latest_run"] = {
                    "id": str(latest_rec.id),
                    "status": latest_rec.status,
                    "total_discrepancies": latest_rec.total_discrepancies,
                    "completed_at": latest_rec.completed_at.isoformat() if latest_rec.completed_at else None,
                }
        except Exception:
            pass

    overall_ok = analytics_db_ok and consumer_ok
    body = {
        "status": "ok" if overall_ok else "degraded",
        "liveness": "alive",
        "database": "up" if analytics_db_ok else "down",
        "databases": {
            "analytics": "up" if analytics_db_ok else "down",
            "primary": "up" if primary_db_ok else "down",
        },
        "rabbitmq": {
            "enabled": bool(consumer_state.get("enabled", False)),
            "connected": rabbitmq_connected,
        },
        "consumer": consumer_state,
        "rebuild": rebuild_info,
        "reconciliation": reconciliation_info,
    }
    return JSONResponse(
        status_code=status.HTTP_200_OK if overall_ok else status.HTTP_503_SERVICE_UNAVAILABLE,
        content=body,
    )


@router.get("/metrics", response_class=PlainTextResponse)
async def metrics_endpoint(request: Request) -> PlainTextResponse:
    metrics: AnalyticsMetrics = getattr(request.app.state, "metrics", None) or AnalyticsMetrics()
    return PlainTextResponse(
        content=metrics.to_prometheus_text(),
        media_type="text/plain; version=0.0.4; charset=utf-8",
    )
