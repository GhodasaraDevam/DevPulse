from datetime import date, datetime, timedelta, timezone
from uuid import UUID

from fastapi import APIRouter, Depends, HTTPException, Query, status
from sqlalchemy.ext.asyncio import AsyncSession

from analytics.calculator import (
    calculate_bottlenecks,
    calculate_cycle_time,
    calculate_sprint_burndown,
    calculate_sprint_velocity,
    calculate_team_workload,
    calculate_throughput,
)
from analytics.schemas import (
    BottleneckResponse,
    BurndownResponse,
    CycleTimeResponse,
    ThroughputResponse,
    VelocityResponse,
    WorkloadResponse,
)
from core.config import Settings, get_settings
from core.security import AuthenticatedUser, require_workspace_member
from db.session import get_db_session
from repositories.analytics_repository import AnalyticsReadRepository

router = APIRouter(prefix="/api/v1/analytics", tags=["analytics"])


async def _ensure_project_in_workspace(
    repo: AnalyticsReadRepository,
    workspace_id: UUID,
    project_id: UUID,
) -> None:
    if not await repo.project_exists_in_workspace(workspace_id, project_id):
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Project not found",
        )


def _validate_date_range(start_date: date | None, end_date: date | None) -> None:
    if start_date is not None and end_date is not None and end_date < start_date:
        raise HTTPException(
            status_code=status.HTTP_422_UNPROCESSABLE_CONTENT,
            detail="end_date must be on or after start_date",
        )


@router.get(
    "/workspaces/{workspace_id}/projects/{project_id}/velocity",
    response_model=VelocityResponse,
)
async def get_sprint_velocity(
    workspace_id: UUID,
    project_id: UUID,
    _user: AuthenticatedUser = Depends(require_workspace_member),
    session: AsyncSession = Depends(get_db_session),
) -> VelocityResponse:
    repo = AnalyticsReadRepository(session)
    await _ensure_project_in_workspace(repo, workspace_id, project_id)

    sprints = await repo.get_sprints(workspace_id, project_id)
    sprint_issues = await repo.get_sprint_issues(workspace_id, project_id)
    sprint_issue_history = await repo.get_sprint_issue_history(workspace_id, project_id)
    issues = await repo.get_issues(workspace_id, project_id)
    status_history = await repo.get_status_history_by_issue(workspace_id, project_id)

    return calculate_sprint_velocity(
        workspace_id=workspace_id,
        project_id=project_id,
        sprints=sprints,
        sprint_issues=sprint_issues,
        sprint_issue_history=sprint_issue_history,
        issues_by_id={i.issue_id: i for i in issues},
        status_history_by_issue=status_history,
    )


@router.get(
    "/workspaces/{workspace_id}/projects/{project_id}/burndown",
    response_model=BurndownResponse,
)
async def get_sprint_burndown(
    workspace_id: UUID,
    project_id: UUID,
    sprint_id: UUID | None = Query(default=None),
    _user: AuthenticatedUser = Depends(require_workspace_member),
    session: AsyncSession = Depends(get_db_session),
) -> BurndownResponse:
    repo = AnalyticsReadRepository(session)
    await _ensure_project_in_workspace(repo, workspace_id, project_id)

    sprint = (
        await repo.get_sprint(workspace_id, project_id, sprint_id)
        if sprint_id is not None
        else await repo.get_default_sprint(workspace_id, project_id)
    )
    if sprint is None:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Sprint not found",
        )

    sprint_issue_history = await repo.get_sprint_issue_history(
        workspace_id, project_id, sprint_id=sprint.sprint_id
    )
    issues = await repo.get_issues(workspace_id, project_id)
    status_history = await repo.get_status_history_by_issue(workspace_id, project_id)

    return calculate_sprint_burndown(
        workspace_id=workspace_id,
        project_id=project_id,
        sprint=sprint,
        sprint_issue_history=sprint_issue_history,
        issues_by_id={i.issue_id: i for i in issues},
        status_history_by_issue=status_history,
    )


@router.get(
    "/workspaces/{workspace_id}/projects/{project_id}/throughput",
    response_model=ThroughputResponse,
)
async def get_throughput(
    workspace_id: UUID,
    project_id: UUID,
    start_date: date | None = Query(default=None),
    end_date: date | None = Query(default=None),
    _user: AuthenticatedUser = Depends(require_workspace_member),
    session: AsyncSession = Depends(get_db_session),
) -> ThroughputResponse:
    resolved_end = end_date or datetime.now(timezone.utc).date()
    resolved_start = start_date or (resolved_end - timedelta(days=29))
    _validate_date_range(resolved_start, resolved_end)

    repo = AnalyticsReadRepository(session)
    await _ensure_project_in_workspace(repo, workspace_id, project_id)

    done_events = await repo.get_done_status_events(workspace_id, project_id)
    issues = await repo.get_issues(workspace_id, project_id)

    return calculate_throughput(
        workspace_id=workspace_id,
        project_id=project_id,
        start_date=resolved_start,
        end_date=resolved_end,
        done_events=done_events,
        issues_by_id={i.issue_id: i for i in issues},
    )


@router.get(
    "/workspaces/{workspace_id}/projects/{project_id}/cycle-time",
    response_model=CycleTimeResponse,
)
async def get_cycle_time(
    workspace_id: UUID,
    project_id: UUID,
    start_date: date | None = Query(default=None),
    end_date: date | None = Query(default=None),
    _user: AuthenticatedUser = Depends(require_workspace_member),
    session: AsyncSession = Depends(get_db_session),
) -> CycleTimeResponse:
    _validate_date_range(start_date, end_date)

    repo = AnalyticsReadRepository(session)
    await _ensure_project_in_workspace(repo, workspace_id, project_id)

    issues = await repo.get_issues(workspace_id, project_id)
    status_history = await repo.get_status_history_by_issue(workspace_id, project_id)

    return calculate_cycle_time(
        workspace_id=workspace_id,
        project_id=project_id,
        issues_by_id={i.issue_id: i for i in issues},
        status_history_by_issue=status_history,
        start_date=start_date,
        end_date=end_date,
    )


@router.get(
    "/workspaces/{workspace_id}/projects/{project_id}/workload",
    response_model=WorkloadResponse,
)
async def get_workload(
    workspace_id: UUID,
    project_id: UUID,
    _user: AuthenticatedUser = Depends(require_workspace_member),
    session: AsyncSession = Depends(get_db_session),
) -> WorkloadResponse:
    repo = AnalyticsReadRepository(session)
    await _ensure_project_in_workspace(repo, workspace_id, project_id)

    issues = await repo.get_issues(workspace_id, project_id)
    return calculate_team_workload(
        workspace_id=workspace_id,
        project_id=project_id,
        issues=issues,
    )


@router.get(
    "/workspaces/{workspace_id}/projects/{project_id}/bottlenecks",
    response_model=BottleneckResponse,
)
async def get_bottlenecks(
    workspace_id: UUID,
    project_id: UUID,
    in_progress_hours: float | None = Query(default=None, gt=0.0),
    in_review_hours: float | None = Query(default=None, gt=0.0),
    todo_hours: float | None = Query(default=None, gt=0.0),
    default_hours: float | None = Query(default=None, gt=0.0),
    _user: AuthenticatedUser = Depends(require_workspace_member),
    session: AsyncSession = Depends(get_db_session),
    settings: Settings = Depends(get_settings),
) -> BottleneckResponse:
    repo = AnalyticsReadRepository(session)
    await _ensure_project_in_workspace(repo, workspace_id, project_id)

    issues = await repo.get_issues(workspace_id, project_id)
    status_history = await repo.get_status_history_by_issue(workspace_id, project_id)

    thresholds = {
        "IN_PROGRESS": in_progress_hours or settings.bottleneck_in_progress_hours_threshold,
        "IN_REVIEW": in_review_hours or settings.bottleneck_in_review_hours_threshold,
        "TODO": todo_hours or settings.bottleneck_todo_hours_threshold,
    }
    resolved_default = default_hours or settings.bottleneck_default_hours_threshold

    return calculate_bottlenecks(
        workspace_id=workspace_id,
        project_id=project_id,
        issues=issues,
        status_history_by_issue=status_history,
        thresholds_by_status=thresholds,
        default_threshold_hours=resolved_default,
    )
