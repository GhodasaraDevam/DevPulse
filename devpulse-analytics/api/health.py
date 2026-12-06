from fastapi import APIRouter, Request, status
from fastapi.responses import JSONResponse

from db.session import get_db_manager

router = APIRouter(tags=["health"])


@router.get("/health")
async def health_check(request: Request) -> JSONResponse:
    db_manager = getattr(request.app.state, "db_manager", None) or get_db_manager()
    db_ok = await db_manager.check_health()

    consumer = getattr(request.app.state, "consumer", None)
    if consumer is not None:
        consumer_state = consumer.state.to_dict()
        consumer_ok = (not consumer.state.enabled) or (
            consumer.state.connected and consumer.state.consuming
        )
    else:
        consumer_state = {"enabled": False, "connected": False, "consuming": False}
        consumer_ok = True

    overall_ok = db_ok and consumer_ok
    body = {
        "status": "ok" if overall_ok else "degraded",
        "database": "up" if db_ok else "down",
        "consumer": consumer_state,
    }
    return JSONResponse(
        status_code=status.HTTP_200_OK if overall_ok else status.HTTP_503_SERVICE_UNAVAILABLE,
        content=body,
    )
