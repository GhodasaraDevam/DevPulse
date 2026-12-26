import logging
from datetime import datetime
from uuid import UUID

from sqlalchemy import func, select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession

from db.models import (
    DefectProjection,
    DefectStatusHistory,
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
    DefectEventPayload,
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


logger = logging.getLogger(__name__)


def _is_newer_or_equal(candidate: datetime, current: datetime | None) -> bool:
    """Return True if candidate is at least as recent as current (legacy timestamp fallback)."""
    if current is None:
        return True
    return normalize_utc(candidate) >= normalize_utc(current)


def _is_strictly_newer(candidate: datetime, current: datetime | None) -> bool:
    """Return True only if current is unset or candidate is strictly newer than current."""
    if current is None:
        return True
    return normalize_utc(candidate) > normalize_utc(current)


def _should_apply_event(
    candidate_seq: int | None,
    candidate_at: datetime,
    current_seq: int | None,
    current_at: datetime | None,
    *,
    is_creation: bool = False,
    context: str = "",
) -> bool:
    """Determine whether an incoming event should update projection state.

    Ordering precedence:
    1. When both candidate and current have producer-assigned aggregateSequence,
       compare sequences strictly (candidate_seq > current_seq).
    2. When candidate has aggregateSequence and current does not (new projection,
       stub, or legacy unsequenced state), apply and establish sequence ordering.
    3. When candidate lacks aggregateSequence but current already has sequence
       ordering, reject the state mutation: missing metadata is never proof of currency.
    4. When neither has aggregateSequence (legacy compatibility), fall back to occurredAt.
    """
    if candidate_seq is not None and current_seq is not None:
        return candidate_seq > current_seq
    if candidate_seq is not None and current_seq is None:
        return True
    if candidate_seq is None and current_seq is not None:
        logger.warning(
            "Rejecting unsequenced legacy event against sequenced projection (%s)",
            context or "unknown",
        )
        return False
    if is_creation:
        return _is_strictly_newer(candidate_at, current_at)
    return _is_newer_or_equal(candidate_at, current_at)


def _max_seq(a: int | None, b: int | None) -> int | None:
    if a is None:
        return b
    if b is None:
        return a
    return max(a, b)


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

        bind = self._session.get_bind()
        is_sqlite = bind is not None and bind.dialect.name == "sqlite"
        processed_seq: int | None = None
        if is_sqlite:
            max_seq = await self._session.scalar(
                select(func.coalesce(func.max(ProcessedEvent.processed_seq), 0))
            )
            processed_seq = int(max_seq or 0) + 1

        record = ProcessedEvent(
            event_id=envelope.eventId,
            event_type=envelope.eventType,
            aggregate_type=envelope.aggregateType,
            aggregate_id=envelope.aggregateId,
            event_version=envelope.eventVersion,
            aggregate_sequence=envelope.aggregateSequence,
            processed_seq=processed_seq,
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
        seq = envelope.aggregateSequence
        if ws is None:
            ws = WorkspaceProjection(
                workspace_id=payload.workspaceId,
                name=payload.name,
                slug=payload.slug,
                is_deleted=envelope.eventType == "WORKSPACE_DELETED",
                deleted_at=occurred_at if envelope.eventType == "WORKSPACE_DELETED" else None,
                last_event_at=occurred_at,
                last_event_sequence=seq,
            )
            self._session.add(ws)
            return

        if _should_apply_event(
            seq,
            occurred_at,
            ws.last_event_sequence,
            ws.last_event_at,
            is_creation=envelope.eventType == "WORKSPACE_CREATED",
            context=f"workspace:{payload.workspaceId}:{envelope.eventType}",
        ):
            if payload.name is not None:
                ws.name = payload.name
            if payload.slug is not None:
                ws.slug = payload.slug
            if envelope.eventType == "WORKSPACE_DELETED":
                ws.is_deleted = True
                ws.deleted_at = occurred_at
            ws.last_event_at = occurred_at
            ws.last_event_sequence = _max_seq(ws.last_event_sequence, seq)

    async def apply_project_created(
        self, envelope: DomainEventEnvelope, payload: ProjectCreatedPayload
    ) -> None:
        proj = await self._session.get(ProjectProjection, payload.projectId)
        occurred_at = envelope.occurredAt
        seq = envelope.aggregateSequence
        if proj is None:
            proj = ProjectProjection(
                project_id=payload.projectId,
                workspace_id=payload.workspaceId,
                name=payload.name,
                project_key=payload.projectKey,
                status=payload.status,
                last_event_at=occurred_at,
                last_event_sequence=seq,
            )
            self._session.add(proj)
            return

        newer = _should_apply_event(
            seq,
            occurred_at,
            proj.last_event_sequence,
            proj.last_event_at,
            is_creation=True,
            context=f"project:{payload.projectId}:PROJECT_CREATED",
        )
        if proj.name is None or newer:
            proj.name = payload.name or proj.name
        if proj.project_key is None or newer:
            proj.project_key = payload.projectKey or proj.project_key
        if payload.status is not None and (proj.status is None or newer):
            proj.status = payload.status
        if newer:
            proj.last_event_at = occurred_at
            proj.last_event_sequence = _max_seq(proj.last_event_sequence, seq)

    async def apply_project_updated(
        self, envelope: DomainEventEnvelope, payload: ProjectUpdatedPayload
    ) -> None:
        proj = await self._get_or_create_project_stub(
            payload.projectId, payload.workspaceId, envelope.occurredAt
        )
        seq = envelope.aggregateSequence
        if _should_apply_event(
            seq,
            envelope.occurredAt,
            proj.last_event_sequence,
            proj.last_event_at,
            context=f"project:{payload.projectId}:PROJECT_UPDATED",
        ):
            if payload.name is not None:
                proj.name = payload.name
            if payload.projectKey is not None:
                proj.project_key = payload.projectKey
            proj.last_event_at = envelope.occurredAt
            proj.last_event_sequence = _max_seq(proj.last_event_sequence, seq)

    async def apply_project_status_changed(
        self, envelope: DomainEventEnvelope, payload: ProjectStatusChangedPayload
    ) -> None:
        proj = await self._get_or_create_project_stub(
            payload.projectId, payload.workspaceId, envelope.occurredAt
        )
        seq = envelope.aggregateSequence
        if _should_apply_event(
            seq,
            envelope.occurredAt,
            proj.last_event_sequence,
            proj.last_event_at,
            context=f"project:{payload.projectId}:PROJECT_STATUS_CHANGED",
        ):
            proj.status = payload.toStatus
            if payload.projectKey is not None:
                proj.project_key = payload.projectKey
            proj.last_event_at = envelope.occurredAt
            proj.last_event_sequence = _max_seq(proj.last_event_sequence, seq)

    async def apply_project_deleted(
        self, envelope: DomainEventEnvelope, payload: ProjectDeletedPayload
    ) -> None:
        proj = await self._get_or_create_project_stub(
            payload.projectId, payload.workspaceId, envelope.occurredAt
        )
        seq = envelope.aggregateSequence
        if _should_apply_event(
            seq,
            envelope.occurredAt,
            proj.last_event_sequence,
            proj.last_event_at,
            context=f"project:{payload.projectId}:PROJECT_DELETED",
        ):
            proj.is_deleted = True
            proj.deleted_at = envelope.occurredAt
            proj.last_event_at = envelope.occurredAt
            proj.last_event_sequence = _max_seq(proj.last_event_sequence, seq)

    async def apply_issue_created(
        self, envelope: DomainEventEnvelope, payload: IssueCreatedPayload
    ) -> None:
        occurred_at = envelope.occurredAt
        seq = envelope.aggregateSequence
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
                last_event_sequence=seq,
                status_updated_sequence=seq,
                priority_updated_sequence=seq if payload.priority is not None else None,
                assignee_updated_sequence=seq,
            )
            self._session.add(issue)
        else:
            if issue.created_at is None:
                issue.created_at = occurred_at
            if issue.issue_key is None:
                issue.issue_key = payload.issueKey
            newer_overall = _should_apply_event(
                seq,
                occurred_at,
                issue.last_event_sequence,
                issue.last_event_at,
                is_creation=True,
                context=f"issue:{payload.issueId}:ISSUE_CREATED",
            )
            if issue.title is None or newer_overall:
                issue.title = payload.title or issue.title
            if issue.issue_type is None:
                issue.issue_type = payload.issueType
            if issue.reporter_id is None:
                issue.reporter_id = payload.reporterId
            if _should_apply_event(
                seq,
                occurred_at,
                issue.status_updated_sequence,
                issue.status_updated_at,
                is_creation=True,
                context=f"issue:{payload.issueId}:ISSUE_CREATED.status",
            ):
                issue.status = payload.status
                issue.status_updated_at = occurred_at
                issue.status_updated_sequence = _max_seq(issue.status_updated_sequence, seq)
            if payload.priority is not None and _should_apply_event(
                seq,
                occurred_at,
                issue.priority_updated_sequence,
                issue.priority_updated_at,
                is_creation=True,
                context=f"issue:{payload.issueId}:ISSUE_CREATED.priority",
            ):
                issue.priority = payload.priority
                issue.priority_updated_at = occurred_at
                issue.priority_updated_sequence = _max_seq(issue.priority_updated_sequence, seq)
            if _should_apply_event(
                seq,
                occurred_at,
                issue.assignee_updated_sequence,
                issue.assignee_updated_at,
                is_creation=True,
                context=f"issue:{payload.issueId}:ISSUE_CREATED.assignee",
            ):
                issue.assignee_id = payload.assigneeId
                issue.assignee_updated_at = occurred_at
                issue.assignee_updated_sequence = _max_seq(issue.assignee_updated_sequence, seq)
            if newer_overall:
                issue.last_event_at = occurred_at
                issue.last_event_sequence = _max_seq(issue.last_event_sequence, seq)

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
        seq = envelope.aggregateSequence
        if _should_apply_event(
            seq,
            envelope.occurredAt,
            issue.last_event_sequence,
            issue.last_event_at,
            context=f"issue:{payload.issueId}:ISSUE_UPDATED",
        ):
            if payload.issueKey is not None:
                issue.issue_key = payload.issueKey
            if payload.title is not None:
                issue.title = payload.title
            issue.last_event_at = envelope.occurredAt
            issue.last_event_sequence = _max_seq(issue.last_event_sequence, seq)

    async def apply_issue_status_changed(
        self, envelope: DomainEventEnvelope, payload: IssueStatusChangedPayload
    ) -> None:
        occurred_at = envelope.occurredAt
        seq = envelope.aggregateSequence
        issue = await self._get_or_create_issue_stub(
            payload.issueId, payload.workspaceId, payload.projectId, occurred_at
        )
        if payload.issueKey is not None and issue.issue_key is None:
            issue.issue_key = payload.issueKey
        if _should_apply_event(
            seq,
            occurred_at,
            issue.status_updated_sequence,
            issue.status_updated_at,
            context=f"issue:{payload.issueId}:ISSUE_STATUS_CHANGED",
        ):
            issue.status = payload.toStatus
            issue.status_updated_at = occurred_at
            issue.status_updated_sequence = _max_seq(issue.status_updated_sequence, seq)
        if _should_apply_event(
            seq,
            occurred_at,
            issue.last_event_sequence,
            issue.last_event_at,
            context=f"issue:{payload.issueId}:ISSUE_STATUS_CHANGED.last",
        ):
            issue.last_event_at = occurred_at
            issue.last_event_sequence = _max_seq(issue.last_event_sequence, seq)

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
        seq = envelope.aggregateSequence
        issue = await self._get_or_create_issue_stub(
            payload.issueId, payload.workspaceId, payload.projectId, occurred_at
        )
        if _should_apply_event(
            seq,
            occurred_at,
            issue.priority_updated_sequence,
            issue.priority_updated_at,
            context=f"issue:{payload.issueId}:ISSUE_PRIORITY_CHANGED",
        ):
            issue.priority = payload.toPriority
            issue.priority_updated_at = occurred_at
            issue.priority_updated_sequence = _max_seq(issue.priority_updated_sequence, seq)
        if _should_apply_event(
            seq,
            occurred_at,
            issue.last_event_sequence,
            issue.last_event_at,
            context=f"issue:{payload.issueId}:ISSUE_PRIORITY_CHANGED.last",
        ):
            issue.last_event_at = occurred_at
            issue.last_event_sequence = _max_seq(issue.last_event_sequence, seq)

    async def apply_issue_assignee_changed(
        self, envelope: DomainEventEnvelope, payload: IssueAssigneeChangedPayload
    ) -> None:
        occurred_at = envelope.occurredAt
        seq = envelope.aggregateSequence
        issue = await self._get_or_create_issue_stub(
            payload.issueId, payload.workspaceId, payload.projectId, occurred_at
        )
        if _should_apply_event(
            seq,
            occurred_at,
            issue.assignee_updated_sequence,
            issue.assignee_updated_at,
            context=f"issue:{payload.issueId}:ISSUE_ASSIGNEE_CHANGED",
        ):
            issue.assignee_id = payload.toAssigneeId
            issue.assignee_updated_at = occurred_at
            issue.assignee_updated_sequence = _max_seq(issue.assignee_updated_sequence, seq)
        if _should_apply_event(
            seq,
            occurred_at,
            issue.last_event_sequence,
            issue.last_event_at,
            context=f"issue:{payload.issueId}:ISSUE_ASSIGNEE_CHANGED.last",
        ):
            issue.last_event_at = occurred_at
            issue.last_event_sequence = _max_seq(issue.last_event_sequence, seq)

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
        seq = envelope.aggregateSequence
        issue = await self._get_or_create_issue_stub(
            payload.issueId, payload.workspaceId, payload.projectId, occurred_at
        )
        if _should_apply_event(
            seq,
            occurred_at,
            issue.last_event_sequence,
            issue.last_event_at,
            context=f"issue:{payload.issueId}:ISSUE_DELETED",
        ):
            issue.is_deleted = True
            issue.deleted_at = occurred_at
            issue.last_event_at = occurred_at
            issue.last_event_sequence = _max_seq(issue.last_event_sequence, seq)

    async def apply_sprint_created(
        self, envelope: DomainEventEnvelope, payload: SprintCreatedPayload
    ) -> None:
        occurred_at = envelope.occurredAt
        seq = envelope.aggregateSequence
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
                last_event_sequence=seq,
            )
            self._session.add(sprint)
            return

        newer = _should_apply_event(
            seq,
            occurred_at,
            sprint.last_event_sequence,
            sprint.last_event_at,
            is_creation=True,
            context=f"sprint:{payload.sprintId}:SPRINT_CREATED",
        )
        if sprint.name is None or newer:
            sprint.name = payload.name or sprint.name
        if sprint.status is None or newer:
            sprint.status = payload.status or sprint.status or "PLANNED"
        if sprint.start_date is None or newer:
            sprint.start_date = payload.startDate or sprint.start_date
        if sprint.end_date is None or newer:
            sprint.end_date = payload.endDate or sprint.end_date
        if newer:
            sprint.last_event_at = occurred_at
            sprint.last_event_sequence = _max_seq(sprint.last_event_sequence, seq)

    async def apply_sprint_updated(
        self, envelope: DomainEventEnvelope, payload: SprintUpdatedPayload
    ) -> None:
        occurred_at = envelope.occurredAt
        seq = envelope.aggregateSequence
        sprint = await self._get_or_create_sprint_stub(
            payload.sprintId, payload.workspaceId, payload.projectId, occurred_at
        )
        if _should_apply_event(
            seq,
            occurred_at,
            sprint.last_event_sequence,
            sprint.last_event_at,
            context=f"sprint:{payload.sprintId}:SPRINT_UPDATED",
        ):
            if payload.name is not None:
                sprint.name = payload.name
            if payload.startDate is not None:
                sprint.start_date = payload.startDate
            if payload.endDate is not None:
                sprint.end_date = payload.endDate
            sprint.last_event_at = occurred_at
            sprint.last_event_sequence = _max_seq(sprint.last_event_sequence, seq)

    async def apply_sprint_started(
        self, envelope: DomainEventEnvelope, payload: SprintLifecyclePayload
    ) -> None:
        occurred_at = envelope.occurredAt
        seq = envelope.aggregateSequence
        sprint = await self._get_or_create_sprint_stub(
            payload.sprintId, payload.workspaceId, payload.projectId, occurred_at
        )
        if sprint.started_at is None or _should_apply_event(
            seq,
            occurred_at,
            sprint.last_event_sequence,
            sprint.started_at,
            context=f"sprint:{payload.sprintId}:SPRINT_STARTED.started_at",
        ):
            sprint.started_at = occurred_at
        if _should_apply_event(
            seq,
            occurred_at,
            sprint.last_event_sequence,
            sprint.last_event_at,
            context=f"sprint:{payload.sprintId}:SPRINT_STARTED",
        ):
            if sprint.status != "COMPLETED":
                sprint.status = "ACTIVE"
            if payload.name is not None:
                sprint.name = payload.name
            sprint.last_event_at = occurred_at
            sprint.last_event_sequence = _max_seq(sprint.last_event_sequence, seq)

    async def apply_sprint_completed(
        self, envelope: DomainEventEnvelope, payload: SprintLifecyclePayload
    ) -> None:
        occurred_at = envelope.occurredAt
        seq = envelope.aggregateSequence
        sprint = await self._get_or_create_sprint_stub(
            payload.sprintId, payload.workspaceId, payload.projectId, occurred_at
        )
        if sprint.completed_at is None or _should_apply_event(
            seq,
            occurred_at,
            sprint.last_event_sequence,
            sprint.completed_at,
            context=f"sprint:{payload.sprintId}:SPRINT_COMPLETED.completed_at",
        ):
            sprint.completed_at = occurred_at
        if _should_apply_event(
            seq,
            occurred_at,
            sprint.last_event_sequence,
            sprint.last_event_at,
            context=f"sprint:{payload.sprintId}:SPRINT_COMPLETED",
        ):
            sprint.status = "COMPLETED"
            if payload.name is not None:
                sprint.name = payload.name
            sprint.last_event_at = occurred_at
            sprint.last_event_sequence = _max_seq(sprint.last_event_sequence, seq)

    async def apply_sprint_deleted(
        self, envelope: DomainEventEnvelope, payload: SprintLifecyclePayload
    ) -> None:
        occurred_at = envelope.occurredAt
        seq = envelope.aggregateSequence
        sprint = await self._get_or_create_sprint_stub(
            payload.sprintId, payload.workspaceId, payload.projectId, occurred_at
        )
        if _should_apply_event(
            seq,
            occurred_at,
            sprint.last_event_sequence,
            sprint.last_event_at,
            context=f"sprint:{payload.sprintId}:SPRINT_DELETED",
        ):
            sprint.is_deleted = True
            sprint.deleted_at = occurred_at
            sprint.last_event_at = occurred_at
            sprint.last_event_sequence = _max_seq(sprint.last_event_sequence, seq)

    async def apply_sprint_issue_assigned(
        self, envelope: DomainEventEnvelope, payload: SprintIssuePayload
    ) -> None:
        occurred_at = envelope.occurredAt
        seq = envelope.aggregateSequence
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
                    last_event_sequence=seq,
                )
            )
        elif _should_apply_event(
            seq,
            occurred_at,
            link.last_event_sequence,
            link.last_event_at,
            context=f"sprint_issue:{payload.sprintId}:{payload.issueId}:ASSIGNED",
        ):
            link.assigned_at = occurred_at
            link.removed_at = None
            link.is_active = True
            link.last_event_at = occurred_at
            link.last_event_sequence = _max_seq(link.last_event_sequence, seq)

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
        seq = envelope.aggregateSequence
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
                    last_event_sequence=seq,
                )
            )
        elif _should_apply_event(
            seq,
            occurred_at,
            link.last_event_sequence,
            link.last_event_at,
            context=f"sprint_issue:{payload.sprintId}:{payload.issueId}:REMOVED",
        ):
            link.removed_at = occurred_at
            link.is_active = False
            link.last_event_at = occurred_at
            link.last_event_sequence = _max_seq(link.last_event_sequence, seq)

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

    async def apply_defect_event(
        self, envelope: DomainEventEnvelope, payload: DefectEventPayload
    ) -> None:
        defect = await self._session.get(DefectProjection, payload.defectId)
        if defect is None:
            defect = DefectProjection(
                defect_id=payload.defectId,
                workspace_id=payload.workspaceId,
                project_id=payload.projectId,
                defect_key=payload.defectKey,
                reopen_count=payload.reopenCount or 0,
                is_archived=bool(payload.archived) if payload.archived is not None else False,
                last_event_at=envelope.occurredAt,
            )
            self._session.add(defect)

        if envelope.eventType == "DEFECT_STATUS_CHANGED" and payload.toStatus:
            self._session.add(
                DefectStatusHistory(
                    event_id=envelope.eventId,
                    defect_id=payload.defectId,
                    workspace_id=payload.workspaceId,
                    project_id=payload.projectId,
                    from_status=payload.fromStatus,
                    to_status=payload.toStatus,
                    resolution_type=payload.resolutionType,
                    changed_by_user_id=payload.changedByUserId,
                    actor_qa_role=payload.actorQaRole,
                    occurred_at=envelope.occurredAt,
                )
            )

        should_apply = _should_apply_event(
            envelope.aggregateSequence,
            envelope.occurredAt,
            defect.last_event_sequence,
            defect.last_event_at if defect.status is not None else None,
            is_creation=envelope.eventType == "DEFECT_CREATED",
            context=f"defect:{payload.defectId}:{envelope.eventType}",
        )
        if not should_apply:
            return

        if payload.defectKey is not None:
            defect.defect_key = payload.defectKey
        if payload.severity is not None:
            defect.severity = payload.severity
        if payload.priority is not None:
            defect.priority = payload.priority
        if payload.reopenCount is not None:
            defect.reopen_count = payload.reopenCount
        if payload.archived is not None:
            defect.is_archived = payload.archived

        if envelope.eventType == "DEFECT_CREATED":
            defect.created_at = envelope.occurredAt
            defect.status = payload.status or "NEW"
            defect.status_updated_at = envelope.occurredAt
            defect.status_updated_sequence = envelope.aggregateSequence
            defect.assignee_id = payload.assigneeId
            defect.qa_owner_id = payload.qaOwnerId
        elif envelope.eventType == "DEFECT_STATUS_CHANGED":
            if _should_apply_event(
                envelope.aggregateSequence,
                envelope.occurredAt,
                defect.status_updated_sequence,
                defect.status_updated_at,
                context=f"defect-status:{payload.defectId}",
            ):
                new_status = payload.toStatus or payload.status
                if new_status:
                    defect.status = new_status
                    defect.status_updated_at = envelope.occurredAt
                    defect.status_updated_sequence = envelope.aggregateSequence
                    if new_status == "RESOLVED":
                        defect.resolved_at = envelope.occurredAt
                    elif new_status == "VERIFIED":
                        defect.verified_at = envelope.occurredAt
                    elif new_status == "CLOSED":
                        defect.closed_at = envelope.occurredAt
                if payload.resolutionType is not None:
                    defect.resolution_type = payload.resolutionType
                if payload.assigneeId is not None:
                    defect.assignee_id = payload.assigneeId
                if payload.qaOwnerId is not None:
                    defect.qa_owner_id = payload.qaOwnerId
        elif envelope.eventType == "DEFECT_ASSIGNEE_CHANGED":
            raw_to = payload.toAssigneeId
            defect.assignee_id = UUID(raw_to) if raw_to else payload.assigneeId
        elif envelope.eventType == "DEFECT_QA_OWNER_CHANGED":
            raw_to = payload.toQaOwnerId
            defect.qa_owner_id = UUID(raw_to) if raw_to else payload.qaOwnerId
        elif envelope.eventType == "DEFECT_ARCHIVED":
            defect.is_archived = True
        elif envelope.eventType == "DEFECT_RESTORED":
            defect.is_archived = False

        defect.last_event_at = envelope.occurredAt
        defect.last_event_sequence = _max_seq(defect.last_event_sequence, envelope.aggregateSequence)
