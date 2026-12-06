from datetime import date, datetime, timedelta, timezone
from uuid import UUID, uuid4

from analytics.calculator import (
    calculate_bottlenecks,
    calculate_cycle_time,
    calculate_sprint_burndown,
    calculate_sprint_velocity,
    calculate_team_workload,
    calculate_throughput,
)
from db.models import (
    IssueProjection,
    IssueStatusHistory,
    SprintIssueHistory,
    SprintIssueProjection,
    SprintProjection,
)


def _issue(
    ws: UUID,
    proj: UUID,
    key: str,
    status: str,
    priority: str = "MEDIUM",
    assignee_id: UUID | None = None,
    status_updated_at: datetime | None = None,
    is_deleted: bool = False,
) -> IssueProjection:
    now = datetime(2026, 12, 1, 10, 0, tzinfo=timezone.utc)
    return IssueProjection(
        issue_id=uuid4(),
        workspace_id=ws,
        project_id=proj,
        issue_key=key,
        title=f"Title {key}",
        issue_type="TASK",
        status=status,
        priority=priority,
        assignee_id=assignee_id,
        created_at=now,
        status_updated_at=status_updated_at or now,
        last_event_at=now,
        is_deleted=is_deleted,
    )


def _status_hist(
    issue_id: UUID,
    ws: UUID,
    proj: UUID,
    from_status: str | None,
    to_status: str,
    occurred_at: datetime,
    seq: int = 1,
) -> IssueStatusHistory:
    return IssueStatusHistory(
        id=seq,
        event_id=uuid4(),
        issue_id=issue_id,
        workspace_id=ws,
        project_id=proj,
        from_status=from_status,
        to_status=to_status,
        occurred_at=occurred_at,
    )


def test_sprint_velocity_handles_done_cancelled_and_incomplete() -> None:
    ws, proj = uuid4(), uuid4()
    t0 = datetime(2026, 11, 1, 9, 0, tzinfo=timezone.utc)
    t_end = datetime(2026, 11, 14, 18, 0, tzinfo=timezone.utc)

    sprint = SprintProjection(
        sprint_id=uuid4(),
        workspace_id=ws,
        project_id=proj,
        name="Sprint 1",
        status="COMPLETED",
        start_date=date(2026, 11, 1),
        end_date=date(2026, 11, 14),
        started_at=t0,
        completed_at=t_end,
        last_event_at=t_end,
    )
    i1 = _issue(ws, proj, "DEV-1", "DONE")
    i2 = _issue(ws, proj, "DEV-2", "DONE")
    i3 = _issue(ws, proj, "DEV-3", "CANCELLED")
    i4 = _issue(ws, proj, "DEV-4", "IN_PROGRESS")

    links = [
        SprintIssueProjection(
            sprint_id=sprint.sprint_id,
            issue_id=iss.issue_id,
            workspace_id=ws,
            project_id=proj,
            assigned_at=t0,
            is_active=True,
            last_event_at=t0,
        )
        for iss in (i1, i2, i3, i4)
    ]
    res = calculate_sprint_velocity(
        ws,
        proj,
        [sprint],
        links,
        [],
        {i.issue_id: i for i in (i1, i2, i3, i4)},
        {},
    )
    assert res.unit == "issue_count"
    assert res.completed_sprint_count == 1
    assert res.average_velocity == 2.0
    item = res.sprints[0]
    assert item.total_assigned_issues == 4
    assert item.completed_issues == 2
    assert item.cancelled_issues == 1
    assert item.incomplete_issues == 1
    assert item.completion_rate == round(2 / 3, 4)


def test_sprint_burndown_scope_changes_and_incomplete_history() -> None:
    ws, proj = uuid4(), uuid4()
    sprint = SprintProjection(
        sprint_id=uuid4(),
        workspace_id=ws,
        project_id=proj,
        name="Sprint 2",
        status="ACTIVE",
        start_date=date(2026, 12, 1),
        end_date=date(2026, 12, 3),
        last_event_at=datetime(2026, 12, 1, 8, 0, tzinfo=timezone.utc),
    )
    i1 = _issue(ws, proj, "DEV-1", "DONE")
    i2 = _issue(ws, proj, "DEV-2", "TODO")
    i_no_hist = _issue(ws, proj, "DEV-3", "TODO")

    sprint_hist = [
        SprintIssueHistory(
            id=1,
            event_id=uuid4(),
            sprint_id=sprint.sprint_id,
            issue_id=i1.issue_id,
            workspace_id=ws,
            project_id=proj,
            action="ASSIGNED",
            occurred_at=datetime(2026, 12, 1, 9, 0, tzinfo=timezone.utc),
        ),
        SprintIssueHistory(
            id=2,
            event_id=uuid4(),
            sprint_id=sprint.sprint_id,
            issue_id=i2.issue_id,
            workspace_id=ws,
            project_id=proj,
            action="ASSIGNED",
            occurred_at=datetime(2026, 12, 2, 10, 0, tzinfo=timezone.utc),
        ),
        SprintIssueHistory(
            id=3,
            event_id=uuid4(),
            sprint_id=sprint.sprint_id,
            issue_id=i_no_hist.issue_id,
            workspace_id=ws,
            project_id=proj,
            action="ASSIGNED",
            occurred_at=datetime(2026, 12, 2, 11, 0, tzinfo=timezone.utc),
        ),
    ]
    status_hist = {
        i1.issue_id: [
            _status_hist(i1.issue_id, ws, proj, None, "TODO", datetime(2026, 12, 1, 8, 0, tzinfo=timezone.utc), 1),
            _status_hist(i1.issue_id, ws, proj, "TODO", "DONE", datetime(2026, 12, 2, 15, 0, tzinfo=timezone.utc), 2),
        ],
        i2.issue_id: [
            _status_hist(i2.issue_id, ws, proj, None, "TODO", datetime(2026, 12, 2, 9, 0, tzinfo=timezone.utc), 3),
        ],
    }

    res = calculate_sprint_burndown(
        ws,
        proj,
        sprint,
        sprint_hist,
        {i.issue_id: i for i in (i1, i2, i_no_hist)},
        status_hist,
        as_of=datetime(2026, 12, 2, 20, 0, tzinfo=timezone.utc),
    )
    assert res.has_incomplete_history is True
    assert len(res.points) == 3
    # Day 1: 1 issue in scope, remaining 1
    assert res.points[0].scope_count == 1
    assert res.points[0].actual_remaining == 1
    # Day 2: 2 added (i2 + i_no_hist), i1 DONE, i2 TODO, i_no_hist missing history
    assert res.points[1].scope_count == 3
    assert res.points[1].scope_added == 2
    assert res.points[1].completed_count == 1
    assert res.points[1].actual_remaining == 1
    assert res.points[1].incomplete_history_count == 1
    # Day 3: future
    assert res.points[2].is_future is True
    assert res.points[2].actual_remaining is None


def test_throughput_deduplicates_recompleted_issues() -> None:
    ws, proj = uuid4(), uuid4()
    i1 = _issue(ws, proj, "DEV-1", "DONE")
    i2 = _issue(ws, proj, "DEV-2", "DONE")

    events = [
        _status_hist(i1.issue_id, ws, proj, "IN_PROGRESS", "DONE", datetime(2026, 12, 1, 12, 0, tzinfo=timezone.utc), 1),
        _status_hist(i1.issue_id, ws, proj, "IN_PROGRESS", "DONE", datetime(2026, 12, 3, 14, 0, tzinfo=timezone.utc), 2),
        _status_hist(i2.issue_id, ws, proj, "IN_PROGRESS", "DONE", datetime(2026, 12, 2, 10, 0, tzinfo=timezone.utc), 3),
    ]
    res = calculate_throughput(
        ws,
        proj,
        date(2026, 12, 1),
        date(2026, 12, 3),
        events,
        {i1.issue_id: i1, i2.issue_id: i2},
    )
    assert res.total_completed == 2
    counts = {p.date: p.completed_count for p in res.daily}
    assert counts[date(2026, 12, 1)] == 0
    assert counts[date(2026, 12, 2)] == 1
    assert counts[date(2026, 12, 3)] == 1


def test_cycle_time_handles_reopened_and_excludes_invalid() -> None:
    ws, proj = uuid4(), uuid4()
    i1 = _issue(ws, proj, "DEV-1", "DONE")
    i_invalid = _issue(ws, proj, "DEV-2", "DONE")
    t0 = datetime(2026, 12, 1, 10, 0, tzinfo=timezone.utc)

    history = {
        i1.issue_id: [
            _status_hist(i1.issue_id, ws, proj, "TODO", "IN_PROGRESS", t0, 1),
            _status_hist(i1.issue_id, ws, proj, "IN_PROGRESS", "DONE", t0 + timedelta(hours=4), 2),
            _status_hist(i1.issue_id, ws, proj, "DONE", "TODO", t0 + timedelta(hours=5), 3),
            _status_hist(i1.issue_id, ws, proj, "TODO", "IN_PROGRESS", t0 + timedelta(hours=6), 4),
            _status_hist(i1.issue_id, ws, proj, "IN_PROGRESS", "DONE", t0 + timedelta(hours=14), 5),
        ],
        i_invalid.issue_id: [
            _status_hist(i_invalid.issue_id, ws, proj, "TODO", "DONE", t0 + timedelta(hours=2), 6),
        ],
    }

    res = calculate_cycle_time(
        ws, proj, {i1.issue_id: i1, i_invalid.issue_id: i_invalid}, history
    )
    assert res.completed_cycles_count == 2
    assert res.excluded_incomplete_count == 1
    assert res.min_hours == 4.0
    assert res.max_hours == 8.0
    assert res.average_hours == 6.0


def test_team_workload_and_bottlenecks() -> None:
    ws, proj = uuid4(), uuid4()
    u1 = uuid4()
    now = datetime(2026, 12, 6, 12, 0, tzinfo=timezone.utc)

    i1 = _issue(ws, proj, "DEV-1", "IN_REVIEW", "HIGH", u1, status_updated_at=now - timedelta(hours=30))
    i2 = _issue(ws, proj, "DEV-2", "DONE", "LOW", u1, status_updated_at=now - timedelta(hours=100))
    i3 = _issue(ws, proj, "DEV-3", "IN_PROGRESS", "CRITICAL", None, status_updated_at=now - timedelta(hours=10))

    workload = calculate_team_workload(ws, proj, [i1, i2, i3])
    assert workload.total_issues == 3
    assert len(workload.members) == 1
    assert workload.members[0].assignee_id == u1
    assert workload.members[0].open_issues == 1
    assert workload.unassigned is not None
    assert workload.unassigned.total_issues == 1

    bottlenecks = calculate_bottlenecks(
        ws,
        proj,
        [i1, i2, i3],
        {},
        {"IN_REVIEW": 24.0, "IN_PROGRESS": 48.0},
        48.0,
        as_of=now,
    )
    assert bottlenecks.evaluated_count == 2  # DONE excluded
    assert bottlenecks.flagged_count == 1
    assert bottlenecks.bottlenecks[0].issue_key == "DEV-1"
    assert bottlenecks.bottlenecks[0].excess_hours == 6.0
    assert "exceeding the 24.00h threshold" in bottlenecks.bottlenecks[0].reason
