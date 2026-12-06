from datetime import datetime, timedelta, timezone
from uuid import uuid4

import pytest
from sqlalchemy import func, select

from db.models import (
    IssueAssigneeHistory,
    IssueProjection,
    IssueStatusHistory,
    ProcessedEvent,
    SprintIssueProjection,
    SprintProjection,
)
from db.session import DatabaseManager
from events.processor import DomainEventProcessor, InvalidEventPayloadError
from events.schemas import DomainEventEnvelope


def _make_envelope(
    event_type: str,
    aggregate_type: str,
    aggregate_id,
    occurred_at: datetime,
    payload: dict,
    event_id=None,
) -> DomainEventEnvelope:
    return DomainEventEnvelope(
        eventId=event_id or uuid4(),
        eventType=event_type,
        eventVersion=1,
        aggregateType=aggregate_type,
        aggregateId=aggregate_id,
        occurredAt=occurred_at,
        payload=payload,
    )


async def test_invalid_envelope_raises_payload_error(db_manager: DatabaseManager) -> None:
    processor = DomainEventProcessor()
    async with db_manager.session_factory() as session:
        with pytest.raises(InvalidEventPayloadError):
            await processor.process_raw_bytes(b'{"eventType": "ISSUE_CREATED"}', session)


async def test_unsupported_event_type_is_ignored_safely(db_manager: DatabaseManager) -> None:
    processor = DomainEventProcessor()
    env = _make_envelope(
        "ISSUE_COMMENT_CREATED",
        "issue_comment",
        uuid4(),
        datetime.now(timezone.utc),
        {"commentId": str(uuid4())},
    )
    async with db_manager.session_factory() as session:
        result = await processor.process_envelope(env, session)
    assert result.status == "ignored"

    async with db_manager.session_factory() as session:
        count = await session.scalar(select(func.count()).select_from(ProcessedEvent))
    assert count == 1


async def test_duplicate_event_idempotency(db_manager: DatabaseManager) -> None:
    processor = DomainEventProcessor()
    ws_id = uuid4()
    proj_id = uuid4()
    issue_id = uuid4()
    event_id = uuid4()
    now = datetime.now(timezone.utc)

    env = _make_envelope(
        "ISSUE_CREATED",
        "issue",
        issue_id,
        now,
        {
            "issueId": str(issue_id),
            "workspaceId": str(ws_id),
            "projectId": str(proj_id),
            "issueKey": "DEV-1",
            "title": "First issue",
            "issueType": "TASK",
            "status": "TODO",
            "priority": "HIGH",
            "reporterId": str(uuid4()),
            "assigneeId": None,
        },
        event_id=event_id,
    )

    async with db_manager.session_factory() as session:
        first = await processor.process_envelope(env, session)
    async with db_manager.session_factory() as session:
        second = await processor.process_envelope(env, session)

    assert first.status == "processed"
    assert second.status == "duplicate"

    async with db_manager.session_factory() as session:
        hist_count = await session.scalar(select(func.count()).select_from(IssueStatusHistory))
        proc_count = await session.scalar(select(func.count()).select_from(ProcessedEvent))
    assert hist_count == 1
    assert proc_count == 1


async def test_out_of_order_issue_events_preserve_latest_state(
    db_manager: DatabaseManager,
) -> None:
    processor = DomainEventProcessor()
    ws_id = uuid4()
    proj_id = uuid4()
    issue_id = uuid4()
    assignee_id = uuid4()
    t0 = datetime(2026, 12, 1, 10, 0, tzinfo=timezone.utc)
    t1 = t0 + timedelta(minutes=10)
    t2 = t0 + timedelta(minutes=20)

    # Deliver status change BEFORE issue creation, and assignee change in between
    status_env = _make_envelope(
        "ISSUE_STATUS_CHANGED",
        "issue",
        issue_id,
        t2,
        {
            "issueId": str(issue_id),
            "workspaceId": str(ws_id),
            "projectId": str(proj_id),
            "issueKey": "DEV-42",
            "fromStatus": "TODO",
            "toStatus": "IN_PROGRESS",
            "changedByUserId": str(uuid4()),
        },
    )
    assignee_env = _make_envelope(
        "ISSUE_ASSIGNEE_CHANGED",
        "issue",
        issue_id,
        t1,
        {
            "issueId": str(issue_id),
            "workspaceId": str(ws_id),
            "projectId": str(proj_id),
            "issueKey": "DEV-42",
            "fromAssigneeId": None,
            "toAssigneeId": str(assignee_id),
            "changedByUserId": str(uuid4()),
        },
    )
    created_env = _make_envelope(
        "ISSUE_CREATED",
        "issue",
        issue_id,
        t0,
        {
            "issueId": str(issue_id),
            "workspaceId": str(ws_id),
            "projectId": str(proj_id),
            "issueKey": "DEV-42",
            "title": "Out of order issue",
            "issueType": "BUG",
            "status": "TODO",
            "priority": "CRITICAL",
            "reporterId": str(uuid4()),
            "assigneeId": None,
        },
    )

    for env in (status_env, assignee_env, created_env):
        async with db_manager.session_factory() as session:
            res = await processor.process_envelope(env, session)
            assert res.status == "processed"

    async with db_manager.session_factory() as session:
        issue = await session.get(IssueProjection, issue_id)
        assert issue is not None
        assert issue.status == "IN_PROGRESS"  # not overwritten by older ISSUE_CREATED
        assert issue.assignee_id == assignee_id  # not overwritten by older ISSUE_CREATED
        assert issue.title == "Out of order issue"
        assert issue.priority == "CRITICAL"

        hist_count = await session.scalar(
            select(func.count()).select_from(IssueStatusHistory).where(IssueStatusHistory.issue_id == issue_id)
        )
        assign_count = await session.scalar(
            select(func.count()).select_from(IssueAssigneeHistory).where(IssueAssigneeHistory.issue_id == issue_id)
        )
        assert hist_count == 2
        assert assign_count == 1


async def test_out_of_order_sprint_issue_assignment(db_manager: DatabaseManager) -> None:
    processor = DomainEventProcessor()
    ws_id = uuid4()
    proj_id = uuid4()
    sprint_id = uuid4()
    issue_id = uuid4()
    t0 = datetime(2026, 12, 1, 9, 0, tzinfo=timezone.utc)
    t1 = t0 + timedelta(minutes=5)

    assigned_env = _make_envelope(
        "SPRINT_ISSUE_ASSIGNED",
        "sprint",
        sprint_id,
        t1,
        {
            "sprintId": str(sprint_id),
            "issueId": str(issue_id),
            "issueKey": "DEV-9",
            "projectId": str(proj_id),
            "workspaceId": str(ws_id),
            "assignedByUserId": str(uuid4()),
        },
    )
    sprint_created_env = _make_envelope(
        "SPRINT_CREATED",
        "sprint",
        sprint_id,
        t0,
        {
            "sprintId": str(sprint_id),
            "workspaceId": str(ws_id),
            "projectId": str(proj_id),
            "name": "Sprint 1",
            "status": "PLANNED",
            "startDate": "2026-12-01",
            "endDate": "2026-12-14",
        },
    )

    for env in (assigned_env, sprint_created_env):
        async with db_manager.session_factory() as session:
            await processor.process_envelope(env, session)

    async with db_manager.session_factory() as session:
        sprint = await session.get(SprintProjection, sprint_id)
        link = await session.get(SprintIssueProjection, (sprint_id, issue_id))
        assert sprint is not None
        assert sprint.name == "Sprint 1"
        assert link is not None
        assert link.is_active is True


async def test_equal_timestamp_issue_created_does_not_revert_status_priority_or_assignee(
    db_manager: DatabaseManager,
) -> None:
    processor = DomainEventProcessor()
    ws_id = uuid4()
    proj_id = uuid4()
    issue_id = uuid4()
    assignee_initial = uuid4()
    assignee_updated = uuid4()
    same_ts = datetime(2026, 12, 1, 10, 0, 0, 123456, tzinfo=timezone.utc)

    status_env = _make_envelope(
        "ISSUE_STATUS_CHANGED",
        "issue",
        issue_id,
        same_ts,
        {
            "issueId": str(issue_id),
            "workspaceId": str(ws_id),
            "projectId": str(proj_id),
            "issueKey": "DEV-77",
            "fromStatus": "TODO",
            "toStatus": "IN_PROGRESS",
            "changedByUserId": str(uuid4()),
        },
    )
    priority_env = _make_envelope(
        "ISSUE_PRIORITY_CHANGED",
        "issue",
        issue_id,
        same_ts,
        {
            "issueId": str(issue_id),
            "workspaceId": str(ws_id),
            "projectId": str(proj_id),
            "issueKey": "DEV-77",
            "fromPriority": "LOW",
            "toPriority": "CRITICAL",
            "changedByUserId": str(uuid4()),
        },
    )
    assignee_env = _make_envelope(
        "ISSUE_ASSIGNEE_CHANGED",
        "issue",
        issue_id,
        same_ts,
        {
            "issueId": str(issue_id),
            "workspaceId": str(ws_id),
            "projectId": str(proj_id),
            "issueKey": "DEV-77",
            "fromAssigneeId": str(assignee_initial),
            "toAssigneeId": str(assignee_updated),
            "changedByUserId": str(uuid4()),
        },
    )
    created_env = _make_envelope(
        "ISSUE_CREATED",
        "issue",
        issue_id,
        same_ts,
        {
            "issueId": str(issue_id),
            "workspaceId": str(ws_id),
            "projectId": str(proj_id),
            "issueKey": "DEV-77",
            "title": "Equal timestamp issue",
            "issueType": "BUG",
            "status": "TODO",
            "priority": "LOW",
            "reporterId": str(uuid4()),
            "assigneeId": str(assignee_initial),
        },
    )
    newer_status_env = _make_envelope(
        "ISSUE_STATUS_CHANGED",
        "issue",
        issue_id,
        same_ts + timedelta(seconds=1),
        {
            "issueId": str(issue_id),
            "workspaceId": str(ws_id),
            "projectId": str(proj_id),
            "issueKey": "DEV-77",
            "fromStatus": "IN_PROGRESS",
            "toStatus": "DONE",
            "changedByUserId": str(uuid4()),
        },
    )

    for env in (status_env, priority_env, assignee_env, created_env):
        async with db_manager.session_factory() as session:
            await processor.process_envelope(env, session)

    async with db_manager.session_factory() as session:
        issue = await session.get(IssueProjection, issue_id)
        assert issue is not None
        assert issue.status == "IN_PROGRESS"
        assert issue.priority == "CRITICAL"
        assert issue.assignee_id == assignee_updated
        assert issue.title == "Equal timestamp issue"

    async with db_manager.session_factory() as session:
        await processor.process_envelope(newer_status_env, session)

    async with db_manager.session_factory() as session:
        issue = await session.get(IssueProjection, issue_id)
        assert issue is not None
        assert issue.status == "DONE"


async def test_deletion_before_creation_and_late_update_keeps_issue_deleted(
    db_manager: DatabaseManager,
) -> None:
    from analytics.calculator import calculate_team_workload
    from repositories.analytics_repository import AnalyticsReadRepository

    processor = DomainEventProcessor()
    ws_id = uuid4()
    proj_id = uuid4()
    issue_id = uuid4()
    t0 = datetime(2026, 12, 1, 8, 0, tzinfo=timezone.utc)
    t1 = t0 + timedelta(minutes=5)
    t2 = t0 + timedelta(minutes=10)

    deleted_env = _make_envelope(
        "ISSUE_DELETED",
        "issue",
        issue_id,
        t1,
        {
            "issueId": str(issue_id),
            "workspaceId": str(ws_id),
            "projectId": str(proj_id),
            "issueKey": "DEV-88",
            "title": "Deleted issue",
        },
    )
    created_env = _make_envelope(
        "ISSUE_CREATED",
        "issue",
        issue_id,
        t0,
        {
            "issueId": str(issue_id),
            "workspaceId": str(ws_id),
            "projectId": str(proj_id),
            "issueKey": "DEV-88",
            "title": "Deleted issue",
            "issueType": "TASK",
            "status": "TODO",
            "priority": "MEDIUM",
            "reporterId": str(uuid4()),
            "assigneeId": str(uuid4()),
        },
    )
    updated_env = _make_envelope(
        "ISSUE_UPDATED",
        "issue",
        issue_id,
        t2,
        {
            "issueId": str(issue_id),
            "workspaceId": str(ws_id),
            "projectId": str(proj_id),
            "issueKey": "DEV-88",
            "title": "Late update title",
        },
    )

    for env in (deleted_env, created_env, updated_env):
        async with db_manager.session_factory() as session:
            await processor.process_envelope(env, session)

    async with db_manager.session_factory() as session:
        issue = await session.get(IssueProjection, issue_id)
        assert issue is not None
        assert issue.is_deleted is True

        repo = AnalyticsReadRepository(session)
        issues = await repo.get_issues(ws_id, proj_id)
        workload = calculate_team_workload(ws_id, proj_id, issues)
        assert workload.total_issues == 0


async def test_deletion_before_creation_for_project_and_sprint(
    db_manager: DatabaseManager,
) -> None:
    from db.models import ProjectProjection

    processor = DomainEventProcessor()
    ws_id = uuid4()
    proj_id = uuid4()
    sprint_id = uuid4()
    t0 = datetime(2026, 12, 1, 8, 0, tzinfo=timezone.utc)
    t1 = t0 + timedelta(minutes=5)

    events = [
        _make_envelope(
            "PROJECT_DELETED",
            "project",
            proj_id,
            t1,
            {"projectId": str(proj_id), "workspaceId": str(ws_id), "name": "P1"},
        ),
        _make_envelope(
            "PROJECT_CREATED",
            "project",
            proj_id,
            t0,
            {
                "projectId": str(proj_id),
                "workspaceId": str(ws_id),
                "name": "P1",
                "projectKey": "P1",
                "status": "ACTIVE",
            },
        ),
        _make_envelope(
            "SPRINT_DELETED",
            "sprint",
            sprint_id,
            t1,
            {"sprintId": str(sprint_id), "workspaceId": str(ws_id), "projectId": str(proj_id)},
        ),
        _make_envelope(
            "SPRINT_CREATED",
            "sprint",
            sprint_id,
            t0,
            {
                "sprintId": str(sprint_id),
                "workspaceId": str(ws_id),
                "projectId": str(proj_id),
                "name": "S1",
                "status": "PLANNED",
            },
        ),
    ]

    for env in events:
        async with db_manager.session_factory() as session:
            await processor.process_envelope(env, session)

    async with db_manager.session_factory() as session:
        proj = await session.get(ProjectProjection, proj_id)
        sprint = await session.get(SprintProjection, sprint_id)
        assert proj is not None and proj.is_deleted is True
        assert sprint is not None and sprint.is_deleted is True
