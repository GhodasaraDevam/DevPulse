from __future__ import annotations

from datetime import datetime
from typing import Any
from uuid import UUID

from fastapi import APIRouter, Depends, HTTPException, Query, Request, status
from pydantic import BaseModel, Field

from core.config import Settings, get_settings
from core.security import AuthenticatedUser, require_analytics_admin, require_workspace_member
from db.models import RebuildRun
from db.session import get_db_manager
from services.rebuild_service import (
    AnalyticsRebuildService,
    RebuildConflictError,
    RebuildHandoffError,
    RebuildNotFoundError,
    RebuildTopologyError,
)
from services.reconciliation_service import AnalyticsReconciliationService

router = APIRouter(prefix="/api/v1/analytics", tags=["analytics-operations"])


class RebuildTriggerRequest(BaseModel):
    workspace_id: UUID | None = None
    batch_size: int | None = Field(default=None, ge=1, le=5000)


class RebuildRunResponse(BaseModel):
    id: UUID
    status: str
    workspace_id: UUID | None
    triggered_by: str | None
    batch_size: int
    watermark_at: datetime | None
    started_at: datetime
    completed_at: datetime | None
    updated_at: datetime
    workspaces_processed: int
    projects_processed: int
    issues_processed: int
    sprints_processed: int
    sprint_issues_processed: int
    defects_processed: int | None = None
    defect_history_processed: int | None = None
    last_error: str | None


def _to_rebuild_response(run: RebuildRun) -> RebuildRunResponse:
    return RebuildRunResponse(
        id=run.id,
        status=run.status,
        workspace_id=run.workspace_id,
        triggered_by=run.triggered_by,
        batch_size=run.batch_size,
        watermark_at=run.watermark_at,
        started_at=run.started_at,
        completed_at=run.completed_at,
        updated_at=run.updated_at,
        workspaces_processed=run.workspaces_processed,
        projects_processed=run.projects_processed,
        issues_processed=run.issues_processed,
        sprints_processed=run.sprints_processed,
        sprint_issues_processed=run.sprint_issues_processed,
        defects_processed=getattr(run, "defects_processed", None),
        defect_history_processed=getattr(run, "defect_history_processed", None),
        last_error=run.last_error,
    )


def _get_rebuild_service(request: Request, settings: Settings = Depends(get_settings)) -> AnalyticsRebuildService:
    svc = getattr(request.app.state, "rebuild_service", None)
    if svc is not None:
        return svc
    return AnalyticsRebuildService(settings, get_db_manager())


def _get_reconciliation_service(
    request: Request, settings: Settings = Depends(get_settings)
) -> AnalyticsReconciliationService:
    svc = getattr(request.app.state, "reconciliation_service", None)
    if svc is not None:
        return svc
    return AnalyticsReconciliationService(settings, get_db_manager())


@router.get("/workspaces/{workspace_id}/reconciliation")
async def reconcile_workspace(
    workspace_id: UUID,
    batch_size: int = Query(default=500, ge=1, le=5000),
    max_mismatches: int = Query(default=100, ge=1, le=1000),
    max_scan_rows: int = Query(default=5000, ge=1, le=100000),
    _user: AuthenticatedUser = Depends(require_workspace_member),
    reconciliation_service: AnalyticsReconciliationService = Depends(_get_reconciliation_service),
) -> dict[str, Any]:
    report = await reconciliation_service.reconcile(
        workspace_id=workspace_id,
        batch_size=batch_size,
        max_mismatches=max_mismatches,
        max_scan_rows=max_scan_rows,
    )
    if report.scan_status == "FAILED":
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail=report.error or "Reconciliation scan failed",
        )
    return report.to_dict()


@router.post("/admin/rebuilds", response_model=RebuildRunResponse)
async def trigger_rebuild(
    body: RebuildTriggerRequest | None = None,
    admin_actor: str = Depends(require_analytics_admin),
    rebuild_service: AnalyticsRebuildService = Depends(_get_rebuild_service),
) -> RebuildRunResponse:
    req = body or RebuildTriggerRequest()
    try:
        run = await rebuild_service.start_rebuild(
            workspace_id=req.workspace_id,
            batch_size=req.batch_size,
            triggered_by=admin_actor,
        )
        return _to_rebuild_response(run)
    except RebuildConflictError as exc:
        raise HTTPException(status_code=status.HTTP_409_CONFLICT, detail=str(exc)) from exc
    except (RebuildTopologyError, RebuildHandoffError) as exc:
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail=str(exc),
        ) from exc
    except Exception as exc:
        raise HTTPException(
            status_code=status.HTTP_500_INTERNAL_SERVER_ERROR,
            detail="Analytics rebuild failed; live projections were preserved",
        ) from exc


@router.get("/admin/rebuilds", response_model=list[RebuildRunResponse])
async def list_rebuilds(
    limit: int = Query(default=20, ge=1, le=100),
    _admin: str = Depends(require_analytics_admin),
    rebuild_service: AnalyticsRebuildService = Depends(_get_rebuild_service),
) -> list[RebuildRunResponse]:
    runs = await rebuild_service.list_runs(limit=limit)
    return [_to_rebuild_response(r) for r in runs]


@router.get("/admin/rebuilds/{rebuild_id}", response_model=RebuildRunResponse)
async def get_rebuild_status(
    rebuild_id: UUID,
    _admin: str = Depends(require_analytics_admin),
    rebuild_service: AnalyticsRebuildService = Depends(_get_rebuild_service),
) -> RebuildRunResponse:
    try:
        run = await rebuild_service.get_run(rebuild_id)
        return _to_rebuild_response(run)
    except RebuildNotFoundError as exc:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail=str(exc)) from exc


@router.post("/admin/rebuilds/{rebuild_id}/retry", response_model=RebuildRunResponse)
async def retry_rebuild(
    rebuild_id: UUID,
    admin_actor: str = Depends(require_analytics_admin),
    rebuild_service: AnalyticsRebuildService = Depends(_get_rebuild_service),
) -> RebuildRunResponse:
    try:
        run = await rebuild_service.retry_rebuild(rebuild_id, triggered_by=admin_actor)
        return _to_rebuild_response(run)
    except RebuildNotFoundError as exc:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail=str(exc)) from exc
    except RebuildConflictError as exc:
        raise HTTPException(status_code=status.HTTP_409_CONFLICT, detail=str(exc)) from exc
    except (RebuildTopologyError, RebuildHandoffError) as exc:
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail=str(exc),
        ) from exc
    except Exception as exc:
        raise HTTPException(
            status_code=status.HTTP_500_INTERNAL_SERVER_ERROR,
            detail="Analytics rebuild retry failed; live projections were preserved",
        ) from exc


@router.get("/admin/reconciliation")
async def reconcile_global(
    workspace_id: UUID | None = Query(default=None),
    batch_size: int = Query(default=500, ge=1, le=5000),
    max_mismatches: int = Query(default=100, ge=1, le=1000),
    max_scan_rows: int = Query(default=5000, ge=1, le=100000),
    _admin: str = Depends(require_analytics_admin),
    reconciliation_service: AnalyticsReconciliationService = Depends(_get_reconciliation_service),
) -> dict[str, Any]:
    report = await reconciliation_service.reconcile(
        workspace_id=workspace_id,
        batch_size=batch_size,
        max_mismatches=max_mismatches,
        max_scan_rows=max_scan_rows,
    )
    if report.scan_status == "FAILED":
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail=report.error or "Reconciliation scan failed",
        )
    return report.to_dict()
