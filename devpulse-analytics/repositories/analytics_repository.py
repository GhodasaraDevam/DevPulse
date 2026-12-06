from collections import defaultdict
from uuid import UUID

from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from db.models import (
    IssueProjection,
    IssueStatusHistory,
    ProjectProjection,
    SprintIssueHistory,
    SprintIssueProjection,
    SprintProjection,
)


class AnalyticsReadRepository:
    """Read-only queries against analytics-owned projection tables."""

    def __init__(self, session: AsyncSession) -> None:
        self._session = session

    async def project_exists_in_workspace(
        self, workspace_id: UUID, project_id: UUID
    ) -> bool:
        proj = await self._session.scalar(
            select(ProjectProjection.project_id).where(
                ProjectProjection.project_id == project_id,
                ProjectProjection.workspace_id == workspace_id,
                ProjectProjection.is_deleted.is_(False),
            )
        )
        return proj is not None

    async def get_sprints(
        self, workspace_id: UUID, project_id: UUID
    ) -> list[SprintProjection]:
        result = await self._session.scalars(
            select(SprintProjection)
            .where(
                SprintProjection.workspace_id == workspace_id,
                SprintProjection.project_id == project_id,
                SprintProjection.is_deleted.is_(False),
            )
            .order_by(SprintProjection.start_date.asc().nulls_last(), SprintProjection.last_event_at.asc())
        )
        return list(result.all())

    async def get_sprint(
        self, workspace_id: UUID, project_id: UUID, sprint_id: UUID
    ) -> SprintProjection | None:
        return await self._session.scalar(
            select(SprintProjection).where(
                SprintProjection.sprint_id == sprint_id,
                SprintProjection.workspace_id == workspace_id,
                SprintProjection.project_id == project_id,
                SprintProjection.is_deleted.is_(False),
            )
        )

    async def get_default_sprint(
        self, workspace_id: UUID, project_id: UUID
    ) -> SprintProjection | None:
        active = await self._session.scalar(
            select(SprintProjection).where(
                SprintProjection.workspace_id == workspace_id,
                SprintProjection.project_id == project_id,
                SprintProjection.is_deleted.is_(False),
                SprintProjection.status == "ACTIVE",
            )
        )
        if active is not None:
            return active
        return await self._session.scalar(
            select(SprintProjection)
            .where(
                SprintProjection.workspace_id == workspace_id,
                SprintProjection.project_id == project_id,
                SprintProjection.is_deleted.is_(False),
            )
            .order_by(SprintProjection.end_date.desc().nulls_last(), SprintProjection.last_event_at.desc())
            .limit(1)
        )

    async def get_sprint_issues(
        self, workspace_id: UUID, project_id: UUID
    ) -> list[SprintIssueProjection]:
        result = await self._session.scalars(
            select(SprintIssueProjection).where(
                SprintIssueProjection.workspace_id == workspace_id,
                SprintIssueProjection.project_id == project_id,
            )
        )
        return list(result.all())

    async def get_sprint_issue_history(
        self,
        workspace_id: UUID,
        project_id: UUID,
        sprint_id: UUID | None = None,
    ) -> list[SprintIssueHistory]:
        stmt = select(SprintIssueHistory).where(
            SprintIssueHistory.workspace_id == workspace_id,
            SprintIssueHistory.project_id == project_id,
        )
        if sprint_id is not None:
            stmt = stmt.where(SprintIssueHistory.sprint_id == sprint_id)
        stmt = stmt.order_by(SprintIssueHistory.occurred_at.asc(), SprintIssueHistory.id.asc())
        result = await self._session.scalars(stmt)
        return list(result.all())

    async def get_issues(
        self, workspace_id: UUID, project_id: UUID
    ) -> list[IssueProjection]:
        result = await self._session.scalars(
            select(IssueProjection).where(
                IssueProjection.workspace_id == workspace_id,
                IssueProjection.project_id == project_id,
            )
        )
        return list(result.all())

    async def get_status_history_by_issue(
        self, workspace_id: UUID, project_id: UUID
    ) -> dict[UUID, list[IssueStatusHistory]]:
        result = await self._session.scalars(
            select(IssueStatusHistory)
            .where(
                IssueStatusHistory.workspace_id == workspace_id,
                IssueStatusHistory.project_id == project_id,
            )
            .order_by(IssueStatusHistory.occurred_at.asc(), IssueStatusHistory.id.asc())
        )
        grouped: dict[UUID, list[IssueStatusHistory]] = defaultdict(list)
        for entry in result.all():
            grouped[entry.issue_id].append(entry)
        return dict(grouped)

    async def get_done_status_events(
        self, workspace_id: UUID, project_id: UUID
    ) -> list[IssueStatusHistory]:
        result = await self._session.scalars(
            select(IssueStatusHistory)
            .where(
                IssueStatusHistory.workspace_id == workspace_id,
                IssueStatusHistory.project_id == project_id,
                IssueStatusHistory.to_status == "DONE",
            )
            .order_by(IssueStatusHistory.occurred_at.asc(), IssueStatusHistory.id.asc())
        )
        return list(result.all())
