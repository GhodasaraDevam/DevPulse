from datetime import datetime
from uuid import UUID

from sqlalchemy import select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession

from db.models import (
    IssueAssigneeHistory,
    IssueProjection,
    IssueStatusHistory,
    ProcessedEvent,
    ProjectProjection,
    SprintIssueHistory,
    SprintIssueProjection,
    SprintProjection,
    WorkspaceProjection,
    utcnow,
)
from events.schemas import (
    DomainEventEnvelope,
    IssueAssigneeChangedPayload,
    IssueCreatedPayload,
    IssueDeletedPayload,
    IssuePriorityChangedPayload,
    IssueStatusChangedPayload,
    IssueUpdatedPayload,
    ProjectCreatedPayload,
    ProjectDeletedPayload,
    ProjectStatusChangedPayload,
    ProjectUpdatedPayload,
    SprintCreatedPayload,
    SprintIssuePayload,
    SprintLifecyclePayload,
    SprintUpdatedPayload,
    WorkspaceLifecyclePayload,
    normalize_utc,
)


def _is_newer_or_equal(candidate: datetime, current: datetime | None) -> bool:
    """Return True if candidate is at least as recent as current (used for update events).

    Note: Without a producer-side per-aggregate sequence number, equal-timestamp
    ordering between two genuine update events cannot be determined reliably.
    """
    if current is None:
        return True
    return normalize_utc(candidate) >= normalize_utc(current)


def _is_strictly_newer(candidate: datetime, current: datetime | None) -> bool:
    """Return True only if current is unset or candidate is strictly newer than current.

    Used by creation events so a late-arriving creation event never overwrites
    state already established by a same-timestamp update/transition event.
    """
    if current is None:
        return True
    return normalize_utc(candidate) > normalize_utc(current)


class EventProjectionRepository:
    """Persists processed event markers and analytics projections within a single transaction."""

    def __init__(self, session: AsyncSession) -> None:
        self._session = session

    async def try_record_processed_event(self, envelope: DomainEventEnvelope) -> bool:
        existing = await self._session.scalar(
            select(ProcessedEvent.event_id).where(ProcessedEvent.event_id == envelope.eventId)
        )
        if existing is not None:
            return False

        record = ProcessedEvent(
            event_id=envelope.eventId,
            event_type=envelope.eventType,
            aggregate_type=envelope.aggregateType,
            aggregate_id=envelope.aggregateId,
            event_version=envelope.eventVersion,
            occurred_at=envelope.occurredAt,
            processed_at=utcnow(),
        )
        try:
            async with self._session.begin_nested():
                self._session.add(record)
                await self._session.flush()
            return True
        except IntegrityError:
            return False

    async def apply_workspace_event(
        self, envelope: DomainEventEnvelope, payload: WorkspaceLifecyclePayload
    ) -> None:
        ws = await self._session.get(WorkspaceProjection, payload.workspaceId)
        occurred_at = envelope.occurredAt
        if ws is None:
            ws = WorkspaceProjection(
                workspace_id=payload.workspaceId,
                name=payload.name,
                slug=payload.slug,
                is_deleted=envelope.eventType == "WORKSPACE_DELETED",
                deleted_at=occurred_at if envelope.eventType == "WORKSPACE_DELETED" else None,
                last_event_at=occurred_at,
            )
            self._session.add(ws)
            return

        if _is_newer_or_equal(occurred_at, ws.last_event_at):
            if payload.name is not None:
                ws.name = payload.name
            if payload.slug is not None:
                ws.slug = payload.slug
            ws.last_event_at = occurred_at
        if envelope.eventType == "WORKSPACE_DELETED":
            ws.is_deleted = True
            ws.deleted_at = occurred_at

    async def apply_project_created(
        self, envelope: DomainEventEnvelope, payload: ProjectCreatedPayload
    ) -> None:
        proj = await self._session.get(ProjectProjection, payload.projectId)
        occurred_at = envelope.occurredAt
        if proj is None:
            proj = ProjectProjection(
                project_id=payload.projectId,
                workspace_id=payload.workspaceId,
                name=payload.name,
                project_key=payload.projectKey,
                status=payload.status,
                last_event_at=occurred_at,
            )
            self._session.add(proj)
            return

        if proj.name is None or _is_strictly_newer(occurred_at, proj.last_event_at):
            proj.name = payload.name or proj.name
        if proj.project_key is None or _is_strictly_newer(occurred_at, proj.last_event_at):
            proj.project_key = payload.projectKey or proj.project_key
        if payload.status is not None and proj.status is None:
            proj.status = payload.status
        if _is_strictly_newer(occurred_at, proj.last_event_at):
            proj.last_event_at = occurred_at

    async def apply_project_updated(
        self, envelope: DomainEventEnvelope, payload: ProjectUpdatedPayload
    ) -> None:
        proj = await self._get_or_create_project_stub(
            payload.projectId, payload.workspaceId, envelope.occurredAt
        )
        if _is_newer_or_equal(envelope.occurredAt, proj.last_event_at):
            if payload.name is not None:
                proj.name = payload.name
            if payload.projectKey is not None:
                proj.project_key = payload.projectKey
            proj.last_event_at = envelope.occurredAt

    async def apply_project_status_changed(
        self, envelope: DomainEventEnvelope, payload: ProjectStatusChangedPayload
    ) -> None:
        proj = await self._get_or_create_project_stub(
            payload.projectId, payload.workspaceId, envelope.occurredAt
        )
        if _is_newer_or_equal(envelope.occurredAt, proj.last_event_at):
            proj.status = payload.toStatus
            if payload.projectKey is not None:
                proj.project_key = payload.projectKey
            proj.last_event_at = envelope.occurredAt

    async def apply_project_deleted(
        self, envelope: DomainEventEnvelope, payload: ProjectDeletedPayload
    ) -> None:
        proj = await self._get_or_create_project_stub(
            payload.projectId, payload.workspaceId, envelope.occurredAt
        )
        proj.is_deleted = True
        proj.deleted_at = envelope.occurredAt
        if _is_newer_or_equal(envelope.occurredAt, proj.last_event_at):
            proj.last_event_at = envelope.occurredAt

    async def apply_issue_created(
        self, envelope: DomainEventEnvelope, payload: IssueCreatedPayload
    ) -> None:
        occurred_at = envelope.occurredAt
        issue = await self._session.get(IssueProjection, payload.issueId)
        if issue is None:
            issue = IssueProjection(
                issue_id=payload.issueId,
                workspace_id=payload.workspaceId,
                project_id=payload.projectId,
                issue_key=payload.issueKey,
                title=payload.title,
                issue_type=payload.issueType,
                status=payload.status,
                priority=payload.priority,
                reporter_id=payload.reporterId,
                assignee_id=payload.assigneeId,
                created_at=occurred_at,
                status_updated_at=occurred_at,
                priority_updated_at=occurred_at if payload.priority is not None else None,
                assignee_updated_at=occurred_at,
                last_event_at=occurred_at,
            )
            self._session.add(issue)
        else:
            if issue.created_at is None:
                issue.created_at = occurred_at
            if issue.issue_key is None:
                issue.issue_key = payload.issueKey
            if issue.title is None or _is_strictly_newer(occurred_at, issue.last_event_at):
                issue.title = payload.title or issue.title
            if issue.issue_type is None:
                issue.issue_type = payload.issueType
            if issue.reporter_id is None:
                issue.reporter_id = payload.reporterId
            if _is_strictly_newer(occurred_at, issue.status_updated_at):
                issue.status = payload.status
                issue.status_updated_at = occurred_at
            if payload.priority is not None and _is_strictly_newer(
                occurred_at, issue.priority_updated_at
            ):
                issue.priority = payload.priority
                issue.priority_updated_at = occurred_at
            if _is_strictly_newer(occurred_at, issue.assignee_updated_at):
                issue.assignee_id = payload.assigneeId
                issue.assignee_updated_at = occurred_at
            if _is_strictly_newer(occurred_at, issue.last_event_at):
                issue.last_event_at = occurred_at

        self._session.add(
            IssueStatusHistory(
                event_id=envelope.eventId,
                issue_id=payload.issueId,
                workspace_id=payload.workspaceId,
                project_id=payload.projectId,
                from_status=None,
                to_status=payload.status,
                changed_by_user_id=payload.reporterId,
                occurred_at=occurred_at,
            )
        )
        if payload.assigneeId is not None:
            self._session.add(
                IssueAssigneeHistory(
                    event_id=envelope.eventId,
                    issue_id=payload.issueId,
                    workspace_id=payload.workspaceId,
                    project_id=payload.projectId,
                    from_assignee_id=None,
                    to_assignee_id=payload.assigneeId,
                    changed_by_user_id=payload.reporterId,
                    occurred_at=occurred_at,
                )
            )

    async def apply_issue_updated(
        self, envelope: DomainEventEnvelope, payload: IssueUpdatedPayload
    ) -> None:
        issue = await self._get_or_create_issue_stub(
            payload.issueId, payload.workspaceId, payload.projectId, envelope.occurredAt
        )
        if _is_newer_or_equal(envelope.occurredAt, issue.last_event_at):
            if payload.issueKey is not None:
                issue.issue_key = payload.issueKey
            if payload.title is not None:
                issue.title = payload.title
            issue.last_event_at = envelope.occurredAt

    async def apply_issue_status_changed(
        self, envelope: DomainEventEnvelope, payload: IssueStatusChangedPayload
    ) -> None:
        occurred_at = envelope.occurredAt
        issue = await self._get_or_create_issue_stub(
            payload.issueId, payload.workspaceId, payload.projectId, occurred_at
        )
        if payload.issueKey is not None and issue.issue_key is None:
            issue.issue_key = payload.issueKey
        if _is_newer_or_equal(occurred_at, issue.status_updated_at):
            issue.status = payload.toStatus
            issue.status_updated_at = occurred_at
        if _is_newer_or_equal(occurred_at, issue.last_event_at):
            issue.last_event_at = occurred_at

        self._session.add(
            IssueStatusHistory(
                event_id=envelope.eventId,
                issue_id=payload.issueId,
                workspace_id=payload.workspaceId,
                project_id=payload.projectId,
                from_status=payload.fromStatus,
                to_status=payload.toStatus,
                changed_by_user_id=payload.changedByUserId,
                occurred_at=occurred_at,
            )
        )

    async def apply_issue_priority_changed(
        self, envelope: DomainEventEnvelope, payload: IssuePriorityChangedPayload
    ) -> None:
        occurred_at = envelope.occurredAt
        issue = await self._get_or_create_issue_stub(
            payload.issueId, payload.workspaceId, payload.projectId, occurred_at
        )
        if _is_newer_or_equal(occurred_at, issue.priority_updated_at):
            issue.priority = payload.toPriority
            issue.priority_updated_at = occurred_at
        if _is_newer_or_equal(occurred_at, issue.last_event_at):
            issue.last_event_at = occurred_at

    async def apply_issue_assignee_changed(
        self, envelope: DomainEventEnvelope, payload: IssueAssigneeChangedPayload
    ) -> None:
        occurred_at = envelope.occurredAt
        issue = await self._get_or_create_issue_stub(
            payload.issueId, payload.workspaceId, payload.projectId, occurred_at
        )
        if _is_newer_or_equal(occurred_at, issue.assignee_updated_at):
            issue.assignee_id = payload.toAssigneeId
            issue.assignee_updated_at = occurred_at
        if _is_newer_or_equal(occurred_at, issue.last_event_at):
            issue.last_event_at = occurred_at

        self._session.add(
            IssueAssigneeHistory(
                event_id=envelope.eventId,
                issue_id=payload.issueId,
                workspace_id=payload.workspaceId,
                project_id=payload.projectId,
                from_assignee_id=payload.fromAssigneeId,
                to_assignee_id=payload.toAssigneeId,
                changed_by_user_id=payload.changedByUserId,
                occurred_at=occurred_at,
            )
        )

    async def apply_issue_deleted(
        self, envelope: DomainEventEnvelope, payload: IssueDeletedPayload
    ) -> None:
        occurred_at = envelope.occurredAt
        issue = await self._get_or_create_issue_stub(
            payload.issueId, payload.workspaceId, payload.projectId, occurred_at
        )
        issue.is_deleted = True
        issue.deleted_at = occurred_at
        if _is_newer_or_equal(occurred_at, issue.last_event_at):
            issue.last_event_at = occurred_at

    async def apply_sprint_created(
        self, envelope: DomainEventEnvelope, payload: SprintCreatedPayload
    ) -> None:
        occurred_at = envelope.occurredAt
        sprint = await self._session.get(SprintProjection, payload.sprintId)
        if sprint is None:
            sprint = SprintProjection(
                sprint_id=payload.sprintId,
                workspace_id=payload.workspaceId,
                project_id=payload.projectId,
                name=payload.name,
                status=payload.status or "PLANNED",
                start_date=payload.startDate,
                end_date=payload.endDate,
                last_event_at=occurred_at,
            )
            self._session.add(sprint)
            return

        if sprint.name is None:
            sprint.name = payload.name
        if sprint.status is None:
            sprint.status = payload.status or "PLANNED"
        if sprint.start_date is None:
            sprint.start_date = payload.startDate
        if sprint.end_date is None:
            sprint.end_date = payload.endDate
        if _is_newer_or_equal(occurred_at, sprint.last_event_at):
            sprint.last_event_at = occurred_at

    async def apply_sprint_updated(
        self, envelope: DomainEventEnvelope, payload: SprintUpdatedPayload
    ) -> None:
        occurred_at = envelope.occurredAt
        sprint = await self._get_or_create_sprint_stub(
            payload.sprintId, payload.workspaceId, payload.projectId, occurred_at
        )
        if _is_newer_or_equal(occurred_at, sprint.last_event_at):
            if payload.name is not None:
                sprint.name = payload.name
            if payload.startDate is not None:
                sprint.start_date = payload.startDate
            if payload.endDate is not None:
                sprint.end_date = payload.endDate
            sprint.last_event_at = occurred_at

    async def apply_sprint_started(
        self, envelope: DomainEventEnvelope, payload: SprintLifecyclePayload
    ) -> None:
        occurred_at = envelope.occurredAt
        sprint = await self._get_or_create_sprint_stub(
            payload.sprintId, payload.workspaceId, payload.projectId, occurred_at
        )
        sprint.started_at = occurred_at
        if sprint.status != "COMPLETED" and _is_newer_or_equal(occurred_at, sprint.last_event_at):
            sprint.status = "ACTIVE"
        if _is_newer_or_equal(occurred_at, sprint.last_event_at):
            if payload.name is not None:
                sprint.name = payload.name
            sprint.last_event_at = occurred_at

    async def apply_sprint_completed(
        self, envelope: DomainEventEnvelope, payload: SprintLifecyclePayload
    ) -> None:
        occurred_at = envelope.occurredAt
        sprint = await self._get_or_create_sprint_stub(
            payload.sprintId, payload.workspaceId, payload.projectId, occurred_at
        )
        sprint.completed_at = occurred_at
        if _is_newer_or_equal(occurred_at, sprint.last_event_at):
            sprint.status = "COMPLETED"
            if payload.name is not None:
                sprint.name = payload.name
            sprint.last_event_at = occurred_at

    async def apply_sprint_deleted(
        self, envelope: DomainEventEnvelope, payload: SprintLifecyclePayload
    ) -> None:
        occurred_at = envelope.occurredAt
        sprint = await self._get_or_create_sprint_stub(
            payload.sprintId, payload.workspaceId, payload.projectId, occurred_at
        )
        sprint.is_deleted = True
        sprint.deleted_at = occurred_at
        if _is_newer_or_equal(occurred_at, sprint.last_event_at):
            sprint.last_event_at = occurred_at

    async def apply_sprint_issue_assigned(
        self, envelope: DomainEventEnvelope, payload: SprintIssuePayload
    ) -> None:
        occurred_at = envelope.occurredAt
        await self._get_or_create_sprint_stub(
            payload.sprintId, payload.workspaceId, payload.projectId, occurred_at
        )
        await self._get_or_create_issue_stub(
            payload.issueId, payload.workspaceId, payload.projectId, occurred_at
        )
        link = await self._session.get(
            SprintIssueProjection, (payload.sprintId, payload.issueId)
        )
        if link is None:
            self._session.add(
                SprintIssueProjection(
                    sprint_id=payload.sprintId,
                    issue_id=payload.issueId,
                    workspace_id=payload.workspaceId,
                    project_id=payload.projectId,
                    assigned_at=occurred_at,
                    is_active=True,
                    last_event_at=occurred_at,
                )
            )
        elif _is_newer_or_equal(occurred_at, link.last_event_at):
            link.assigned_at = occurred_at
            link.removed_at = None
            link.is_active = True
            link.last_event_at = occurred_at

        self._session.add(
            SprintIssueHistory(
                event_id=envelope.eventId,
                sprint_id=payload.sprintId,
                issue_id=payload.issueId,
                workspace_id=payload.workspaceId,
                project_id=payload.projectId,
                action="ASSIGNED",
                actor_user_id=payload.assignedByUserId,
                occurred_at=occurred_at,
            )
        )

    async def apply_sprint_issue_removed(
        self, envelope: DomainEventEnvelope, payload: SprintIssuePayload
    ) -> None:
        occurred_at = envelope.occurredAt
        link = await self._session.get(
            SprintIssueProjection, (payload.sprintId, payload.issueId)
        )
        if link is None:
            self._session.add(
                SprintIssueProjection(
                    sprint_id=payload.sprintId,
                    issue_id=payload.issueId,
                    workspace_id=payload.workspaceId,
                    project_id=payload.projectId,
                    removed_at=occurred_at,
                    is_active=False,
                    last_event_at=occurred_at,
                )
            )
        elif _is_newer_or_equal(occurred_at, link.last_event_at):
            link.removed_at = occurred_at
            link.is_active = False
            link.last_event_at = occurred_at

        self._session.add(
            SprintIssueHistory(
                event_id=envelope.eventId,
                sprint_id=payload.sprintId,
                issue_id=payload.issueId,
                workspace_id=payload.workspaceId,
                project_id=payload.projectId,
                action="REMOVED",
                actor_user_id=payload.removedByUserId,
                occurred_at=occurred_at,
            )
        )

    async def _get_or_create_project_stub(
        self, project_id: UUID, workspace_id: UUID, occurred_at: datetime
    ) -> ProjectProjection:
        proj = await self._session.get(ProjectProjection, project_id)
        if proj is None:
            proj = ProjectProjection(
                project_id=project_id,
                workspace_id=workspace_id,
                last_event_at=occurred_at,
            )
            self._session.add(proj)
        return proj

    async def _get_or_create_issue_stub(
        self, issue_id: UUID, workspace_id: UUID, project_id: UUID, occurred_at: datetime
    ) -> IssueProjection:
        issue = await self._session.get(IssueProjection, issue_id)
        if issue is None:
            issue = IssueProjection(
                issue_id=issue_id,
                workspace_id=workspace_id,
                project_id=project_id,
                last_event_at=occurred_at,
            )
            self._session.add(issue)
        return issue

    async def _get_or_create_sprint_stub(
        self, sprint_id: UUID, workspace_id: UUID, project_id: UUID, occurred_at: datetime
    ) -> SprintProjection:
        sprint = await self._session.get(SprintProjection, sprint_id)
        if sprint is None:
            sprint = SprintProjection(
                sprint_id=sprint_id,
                workspace_id=workspace_id,
                project_id=project_id,
                last_event_at=occurred_at,
            )
            self._session.add(sprint)
        return sprint
