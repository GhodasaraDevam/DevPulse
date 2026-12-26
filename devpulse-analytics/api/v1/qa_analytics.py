from datetime import date, datetime, timedelta, timezone
from uuid import UUID

from fastapi import APIRouter, Depends, HTTPException, Query, status
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from analytics.qa_calculator import (
    calculate_qa_defect_summary,
    calculate_qa_defect_trends,
    calculate_qa_workload,
)
from analytics.qa_schemas import (
    QaDefectSummaryResponse,
    QaDefectTrendsResponse,
    QaWorkloadResponse,
)
from core.security import AuthenticatedUser, require_workspace_member
from db.models import DefectProjection, DefectStatusHistory
from db.session import get_db_session

router = APIRouter(prefix="/api/v1/analytics", tags=["qa-analytics"])


async def _load_defects(
    session: AsyncSession, workspace_id: UUID, project_id: UUID | None
) -> list[DefectProjection]:
    stmt = select(DefectProjection).where(
        DefectProjection.workspace_id == workspace_id,
        DefectProjection.is_archived.is_(False),
    )
    if project_id is not None:
        stmt = stmt.where(DefectProjection.project_id == project_id)
    result = await session.scalars(stmt)
    return list(result.all())


@router.get(
    "/workspaces/{workspace_id}/qa/summary",
    response_model=QaDefectSummaryResponse,
)
async def get_qa_defect_summary(
    workspace_id: UUID,
    project_id: UUID | None = Query(default=None),
    _user: AuthenticatedUser = Depends(require_workspace_member),
    session: AsyncSession = Depends(get_db_session),
) -> QaDefectSummaryResponse:
    defects = await _load_defects(session, workspace_id, project_id)
    return calculate_qa_defect_summary(
        workspace_id=workspace_id,
        project_id=project_id,
        defects=defects,
    )


@router.get(
    "/workspaces/{workspace_id}/qa/trends",
    response_model=QaDefectTrendsResponse,
)
async def get_qa_defect_trends(
    workspace_id: UUID,
    project_id: UUID | None = Query(default=None),
    start_date: date | None = Query(default=None),
    end_date: date | None = Query(default=None),
    _user: AuthenticatedUser = Depends(require_workspace_member),
    session: AsyncSession = Depends(get_db_session),
) -> QaDefectTrendsResponse:
    today = datetime.now(timezone.utc).date()
    resolved_end = end_date or today
    resolved_start = start_date or (resolved_end - timedelta(days=29))
    if resolved_end < resolved_start:
        raise HTTPException(
            status_code=status.HTTP_422_UNPROCESSABLE_CONTENT,
            detail="end_date must be on or after start_date",
        )

    defects = await _load_defects(session, workspace_id, project_id)
    start_dt = datetime.combine(resolved_start, datetime.min.time(), tzinfo=timezone.utc)
    end_dt = datetime.combine(resolved_end + timedelta(days=1), datetime.min.time(), tzinfo=timezone.utc)

    hist_stmt = select(DefectStatusHistory).where(
        DefectStatusHistory.workspace_id == workspace_id,
        DefectStatusHistory.occurred_at >= start_dt,
        DefectStatusHistory.occurred_at < end_dt,
    )
    if project_id is not None:
        hist_stmt = hist_stmt.where(DefectStatusHistory.project_id == project_id)
    history = list((await session.scalars(hist_stmt)).all())

    return calculate_qa_defect_trends(
        workspace_id=workspace_id,
        project_id=project_id,
        defects=defects,
        history=history,
        start_date=resolved_start,
        end_date=resolved_end,
    )


@router.get(
    "/workspaces/{workspace_id}/qa/workload",
    response_model=QaWorkloadResponse,
)
async def get_qa_workload(
    workspace_id: UUID,
    project_id: UUID | None = Query(default=None),
    _user: AuthenticatedUser = Depends(require_workspace_member),
    session: AsyncSession = Depends(get_db_session),
) -> QaWorkloadResponse:
    defects = await _load_defects(session, workspace_id, project_id)
    return calculate_qa_workload(
        workspace_id=workspace_id,
        project_id=project_id,
        defects=defects,
    )
