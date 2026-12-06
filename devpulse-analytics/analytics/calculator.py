from collections import defaultdict
from datetime import date, datetime, time, timedelta, timezone
from statistics import median
from uuid import UUID

from analytics.schemas import (
    BottleneckItem,
    BottleneckResponse,
    BurndownPoint,
    BurndownResponse,
    CycleTimeResponse,
    IssueCycleTimeItem,
    MemberWorkloadItem,
    SprintVelocityItem,
    ThroughputPoint,
    ThroughputResponse,
    VelocityResponse,
    WorkloadResponse,
)
from db.models import (
    IssueProjection,
    IssueStatusHistory,
    SprintIssueHistory,
    SprintIssueProjection,
    SprintProjection,
)
from events.schemas import normalize_utc

TERMINAL_STATUSES = frozenset({"DONE", "CANCELLED"})


def _end_of_day_utc(d: date) -> datetime:
    return datetime.combine(d, time(23, 59, 59, 999999), tzinfo=timezone.utc)


def _start_of_day_utc(d: date) -> datetime:
    return datetime.combine(d, time(0, 0, 0), tzinfo=timezone.utc)


def _percentile(sorted_values: list[float], pct: float) -> float:
    if not sorted_values:
        raise ValueError("Cannot compute percentile of empty list")
    if len(sorted_values) == 1:
        return sorted_values[0]
    rank = (len(sorted_values) - 1) * pct
    low = int(rank)
    high = min(low + 1, len(sorted_values) - 1)
    frac = rank - low
    return sorted_values[low] + (sorted_values[high] - sorted_values[low]) * frac


def _issue_status_at(
    history: list[IssueStatusHistory], at_time: datetime
) -> str | None:
    """Returns the latest known status at or before `at_time`, or None if no history exists."""
    target = normalize_utc(at_time)
    latest: IssueStatusHistory | None = None
    for entry in history:
        if normalize_utc(entry.occurred_at) <= target:
            latest = entry
        else:
            break
    return latest.to_status if latest is not None else None


def calculate_sprint_velocity(
    workspace_id: UUID,
    project_id: UUID,
    sprints: list[SprintProjection],
    sprint_issues: list[SprintIssueProjection],
    sprint_issue_history: list[SprintIssueHistory],
    issues_by_id: dict[UUID, IssueProjection],
    status_history_by_issue: dict[UUID, list[IssueStatusHistory]],
) -> VelocityResponse:
    active_links_by_sprint: dict[UUID, set[UUID]] = defaultdict(set)
    for link in sprint_issues:
        if link.is_active:
            active_links_by_sprint[link.sprint_id].add(link.issue_id)

    hist_by_sprint: dict[UUID, list[SprintIssueHistory]] = defaultdict(list)
    for h in sprint_issue_history:
        hist_by_sprint[h.sprint_id].append(h)
    for entries in hist_by_sprint.values():
        entries.sort(key=lambda e: (normalize_utc(e.occurred_at), e.id))

    items: list[SprintVelocityItem] = []
    completed_velocities: list[int] = []

    for sprint in sprints:
        if sprint.is_deleted:
            continue

        cutoff: datetime | None = (
            normalize_utc(sprint.completed_at)
            if sprint.status == "COMPLETED" and sprint.completed_at is not None
            else None
        )

        if cutoff is not None and hist_by_sprint.get(sprint.sprint_id):
            member_ids: set[UUID] = set()
            for entry in hist_by_sprint[sprint.sprint_id]:
                if normalize_utc(entry.occurred_at) <= cutoff:
                    if entry.action == "ASSIGNED":
                        member_ids.add(entry.issue_id)
                    elif entry.action == "REMOVED":
                        member_ids.discard(entry.issue_id)
        else:
            member_ids = set(active_links_by_sprint.get(sprint.sprint_id, set()))

        completed_count = 0
        cancelled_count = 0
        incomplete_count = 0
        total_assigned = 0

        for iid in member_ids:
            issue = issues_by_id.get(iid)
            if issue is not None and issue.is_deleted:
                if issue.deleted_at is None or cutoff is None or normalize_utc(issue.deleted_at) <= cutoff:
                    continue

            total_assigned += 1
            if cutoff is not None:
                status = _issue_status_at(status_history_by_issue.get(iid, []), cutoff)
                if status is None and issue is not None:
                    status = issue.status
            else:
                status = issue.status if issue is not None else None

            if status == "DONE":
                completed_count += 1
            elif status == "CANCELLED":
                cancelled_count += 1
            else:
                incomplete_count += 1

        effective_total = total_assigned - cancelled_count
        completion_rate = (
            round(completed_count / effective_total, 4) if effective_total > 0 else 0.0
        )

        if sprint.status == "COMPLETED":
            completed_velocities.append(completed_count)

        items.append(
            SprintVelocityItem(
                sprint_id=sprint.sprint_id,
                sprint_name=sprint.name,
                status=sprint.status,
                start_date=sprint.start_date,
                end_date=sprint.end_date,
                total_assigned_issues=total_assigned,
                completed_issues=completed_count,
                cancelled_issues=cancelled_count,
                incomplete_issues=incomplete_count,
                completion_rate=completion_rate,
            )
        )

    avg_velocity = (
        round(sum(completed_velocities) / len(completed_velocities), 2)
        if completed_velocities
        else 0.0
    )

    return VelocityResponse(
        workspace_id=workspace_id,
        project_id=project_id,
        unit="issue_count",
        completed_sprint_count=len(completed_velocities),
        average_velocity=avg_velocity,
        sprints=items,
        limitations=[
            "Java Issue model has no story points; velocity is measured in completed issue count.",
            "Cancelled issues are excluded from completed work and completion rate denominator.",
        ],
    )


def calculate_sprint_burndown(
    workspace_id: UUID,
    project_id: UUID,
    sprint: SprintProjection,
    sprint_issue_history: list[SprintIssueHistory],
    issues_by_id: dict[UUID, IssueProjection],
    status_history_by_issue: dict[UUID, list[IssueStatusHistory]],
    as_of: datetime | None = None,
) -> BurndownResponse:
    now_utc = normalize_utc(as_of or datetime.now(timezone.utc))
    today_utc = now_utc.date()

    if sprint.start_date is None or sprint.end_date is None or sprint.end_date < sprint.start_date:
        return BurndownResponse(
            workspace_id=workspace_id,
            project_id=project_id,
            sprint_id=sprint.sprint_id,
            sprint_name=sprint.name,
            sprint_status=sprint.status,
            start_date=sprint.start_date,
            end_date=sprint.end_date,
            has_incomplete_history=True,
            points=[],
            limitations=["Sprint start_date or end_date is missing or invalid in event history."],
        )

    sorted_sprint_hist = sorted(
        sprint_issue_history,
        key=lambda e: (normalize_utc(e.occurred_at), e.id),
    )

    total_days = (sprint.end_date - sprint.start_date).days + 1
    points: list[BurndownPoint] = []
    any_incomplete_history = False

    # Compute initial scope at end of start_date for ideal line baseline
    initial_scope_count = 0
    for idx in range(total_days):
        current_day = sprint.start_date + timedelta(days=idx)
        day_start = _start_of_day_utc(current_day)
        day_end = _end_of_day_utc(current_day)
        is_future = current_day > today_utc

        active_issue_ids: set[UUID] = set()
        added_today = 0
        removed_today = 0

        for entry in sorted_sprint_hist:
            ts = normalize_utc(entry.occurred_at)
            if ts > day_end:
                break
            if entry.action == "ASSIGNED":
                active_issue_ids.add(entry.issue_id)
                if day_start <= ts <= day_end:
                    added_today += 1
            elif entry.action == "REMOVED":
                active_issue_ids.discard(entry.issue_id)
                if day_start <= ts <= day_end:
                    removed_today += 1

        # Exclude issues deleted on or before day_end
        effective_ids: list[UUID] = []
        for iid in active_issue_ids:
            issue = issues_by_id.get(iid)
            if issue is not None and issue.is_deleted and (
                issue.deleted_at is None or normalize_utc(issue.deleted_at) <= day_end
            ):
                continue
            effective_ids.append(iid)

        if idx == 0:
            initial_scope_count = len(effective_ids)

        if total_days == 1:
            ideal_remaining = 0.0
        else:
            ideal_remaining = round(
                initial_scope_count * (1.0 - (idx / (total_days - 1))), 2
            )

        if is_future:
            points.append(
                BurndownPoint(
                    date=current_day,
                    ideal_remaining=ideal_remaining,
                    actual_remaining=None,
                    completed_count=0,
                    cancelled_count=0,
                    scope_count=len(effective_ids),
                    scope_added=added_today,
                    scope_removed=removed_today,
                    incomplete_history_count=0,
                    is_future=True,
                )
            )
            continue

        remaining_count = 0
        completed_count = 0
        cancelled_count = 0
        incomplete_hist_count = 0
        eval_time = min(day_end, now_utc)

        for iid in effective_ids:
            status = _issue_status_at(status_history_by_issue.get(iid, []), eval_time)
            if status is None:
                incomplete_hist_count += 1
                any_incomplete_history = True
                continue
            if status == "DONE":
                completed_count += 1
            elif status == "CANCELLED":
                cancelled_count += 1
            else:
                remaining_count += 1

        points.append(
            BurndownPoint(
                date=current_day,
                ideal_remaining=ideal_remaining,
                actual_remaining=remaining_count,
                completed_count=completed_count,
                cancelled_count=cancelled_count,
                scope_count=len(effective_ids),
                scope_added=added_today,
                scope_removed=removed_today,
                incomplete_history_count=incomplete_hist_count,
                is_future=False,
            )
        )

    limitations = [
        "Burndown is measured in issue count (no story points in Java domain model).",
    ]
    if any_incomplete_history:
        limitations.append(
            "One or more issues lacked status history for a historical day and were excluded from that day's count."
        )

    return BurndownResponse(
        workspace_id=workspace_id,
        project_id=project_id,
        sprint_id=sprint.sprint_id,
        sprint_name=sprint.name,
        sprint_status=sprint.status,
        start_date=sprint.start_date,
        end_date=sprint.end_date,
        has_incomplete_history=any_incomplete_history,
        points=points,
        limitations=limitations,
    )


def calculate_throughput(
    workspace_id: UUID,
    project_id: UUID,
    start_date: date,
    end_date: date,
    done_events: list[IssueStatusHistory],
    issues_by_id: dict[UUID, IssueProjection],
) -> ThroughputResponse:
    start_dt = _start_of_day_utc(start_date)
    end_dt = _end_of_day_utc(end_date)

    # Deduplicate by issue_id: use the latest completion timestamp within [start_dt, end_dt]
    latest_completion_by_issue: dict[UUID, datetime] = {}
    for event in done_events:
        if event.to_status != "DONE":
            continue
        ts = normalize_utc(event.occurred_at)
        if not (start_dt <= ts <= end_dt):
            continue
        issue = issues_by_id.get(event.issue_id)
        if issue is not None and issue.is_deleted:
            continue
        prev = latest_completion_by_issue.get(event.issue_id)
        if prev is None or ts > prev:
            latest_completion_by_issue[event.issue_id] = ts

    counts_by_day: dict[date, int] = defaultdict(int)
    for completed_ts in latest_completion_by_issue.values():
        counts_by_day[completed_ts.date()] += 1

    daily: list[ThroughputPoint] = []
    num_days = (end_date - start_date).days + 1
    for offset in range(num_days):
        d = start_date + timedelta(days=offset)
        daily.append(ThroughputPoint(date=d, completed_count=counts_by_day.get(d, 0)))

    return ThroughputResponse(
        workspace_id=workspace_id,
        project_id=project_id,
        start_date=start_date,
        end_date=end_date,
        total_completed=len(latest_completion_by_issue),
        daily=daily,
        limitations=[
            "Each issue is counted at most once per period (using its latest DONE transition in range)."
        ],
    )


def calculate_cycle_time(
    workspace_id: UUID,
    project_id: UUID,
    issues_by_id: dict[UUID, IssueProjection],
    status_history_by_issue: dict[UUID, list[IssueStatusHistory]],
    start_date: date | None = None,
    end_date: date | None = None,
) -> CycleTimeResponse:
    start_dt = _start_of_day_utc(start_date) if start_date is not None else None
    end_dt = _end_of_day_utc(end_date) if end_date is not None else None

    completed_items: list[IssueCycleTimeItem] = []
    excluded_incomplete = 0

    for issue_id, history in status_history_by_issue.items():
        issue = issues_by_id.get(issue_id)
        if issue is not None and issue.is_deleted:
            continue

        sorted_hist = sorted(history, key=lambda e: (normalize_utc(e.occurred_at), e.id))
        in_progress_start: datetime | None = None
        had_done_without_start = False

        for entry in sorted_hist:
            ts = normalize_utc(entry.occurred_at)
            if entry.to_status == "IN_PROGRESS":
                if in_progress_start is None:
                    in_progress_start = ts
            elif entry.to_status == "DONE":
                if in_progress_start is not None and ts >= in_progress_start:
                    if (start_dt is None or ts >= start_dt) and (end_dt is None or ts <= end_dt):
                        hours = round((ts - in_progress_start).total_seconds() / 3600.0, 2)
                        completed_items.append(
                            IssueCycleTimeItem(
                                issue_id=issue_id,
                                issue_key=issue.issue_key if issue else None,
                                title=issue.title if issue else None,
                                started_at=in_progress_start,
                                completed_at=ts,
                                cycle_time_hours=hours,
                            )
                        )
                    in_progress_start = None
                else:
                    if (start_dt is None or ts >= start_dt) and (end_dt is None or ts <= end_dt):
                        had_done_without_start = True
            elif entry.from_status == "DONE":
                # Reopened issue; wait for next IN_PROGRESS entry
                in_progress_start = None

        if had_done_without_start:
            excluded_incomplete += 1

    durations = sorted(item.cycle_time_hours for item in completed_items)
    if durations:
        avg_h = round(sum(durations) / len(durations), 2)
        med_h = round(float(median(durations)), 2)
        p90_h = round(_percentile(durations, 0.90), 2)
        min_h = durations[0]
        max_h = durations[-1]
    else:
        avg_h = med_h = p90_h = min_h = max_h = None

    completed_items.sort(key=lambda item: item.completed_at, reverse=True)

    return CycleTimeResponse(
        workspace_id=workspace_id,
        project_id=project_id,
        start_date=start_date,
        end_date=end_date,
        completed_cycles_count=len(completed_items),
        excluded_incomplete_count=excluded_incomplete,
        average_hours=avg_h,
        median_hours=med_h,
        p90_hours=p90_h,
        min_hours=min_h,
        max_hours=max_h,
        issues=completed_items,
        limitations=[
            "Cycle time measures IN_PROGRESS -> DONE transitions; issues completed without an IN_PROGRESS event are excluded."
        ],
    )


def calculate_team_workload(
    workspace_id: UUID,
    project_id: UUID,
    issues: list[IssueProjection],
) -> WorkloadResponse:
    grouped: dict[UUID | None, list[IssueProjection]] = defaultdict(list)
    total = 0
    for issue in issues:
        if issue.is_deleted:
            continue
        total += 1
        grouped[issue.assignee_id].append(issue)

    def _build_item(assignee_id: UUID | None, member_issues: list[IssueProjection]) -> MemberWorkloadItem:
        by_status: dict[str, int] = defaultdict(int)
        by_priority: dict[str, int] = defaultdict(int)
        open_count = 0
        for iss in member_issues:
            status_val = iss.status or "UNKNOWN"
            priority_val = iss.priority or "UNKNOWN"
            by_status[status_val] += 1
            by_priority[priority_val] += 1
            if status_val not in TERMINAL_STATUSES:
                open_count += 1
        return MemberWorkloadItem(
            assignee_id=assignee_id,
            total_issues=len(member_issues),
            open_issues=open_count,
            by_status=dict(sorted(by_status.items())),
            by_priority=dict(sorted(by_priority.items())),
        )

    unassigned_item = (
        _build_item(None, grouped.pop(None)) if None in grouped else None
    )
    members = [
        _build_item(uid, member_issues) for uid, member_issues in grouped.items()
    ]
    members.sort(key=lambda m: (-m.open_issues, -m.total_issues, str(m.assignee_id)))

    return WorkloadResponse(
        workspace_id=workspace_id,
        project_id=project_id,
        total_issues=total,
        members=members,
        unassigned=unassigned_item,
        limitations=[
            "Domain events contain assigneeId UUIDs without user display names or emails."
        ],
    )


def calculate_bottlenecks(
    workspace_id: UUID,
    project_id: UUID,
    issues: list[IssueProjection],
    status_history_by_issue: dict[UUID, list[IssueStatusHistory]],
    thresholds_by_status: dict[str, float],
    default_threshold_hours: float,
    as_of: datetime | None = None,
) -> BottleneckResponse:
    now_utc = normalize_utc(as_of or datetime.now(timezone.utc))
    evaluated = 0
    excluded_incomplete = 0
    bottlenecks: list[BottleneckItem] = []

    for issue in issues:
        if issue.is_deleted:
            continue
        if issue.status is None or issue.status in TERMINAL_STATUSES:
            continue

        evaluated += 1
        history = sorted(
            status_history_by_issue.get(issue.issue_id, []),
            key=lambda e: (normalize_utc(e.occurred_at), e.id),
        )
        entered_at: datetime | None = None
        if history:
            latest = history[-1]
            if latest.to_status == issue.status:
                entered_at = normalize_utc(latest.occurred_at)
        if entered_at is None and issue.status_updated_at is not None:
            entered_at = normalize_utc(issue.status_updated_at)

        if entered_at is None:
            excluded_incomplete += 1
            continue

        hours_in_status = round(max(0.0, (now_utc - entered_at).total_seconds() / 3600.0), 2)
        threshold = thresholds_by_status.get(issue.status, default_threshold_hours)
        if hours_in_status >= threshold:
            excess = round(hours_in_status - threshold, 2)
            label = issue.issue_key or str(issue.issue_id)
            reason = (
                f"Issue {label} has been in {issue.status} for {hours_in_status:.2f}h, "
                f"exceeding the {threshold:.2f}h threshold by {excess:.2f}h."
            )
            bottlenecks.append(
                BottleneckItem(
                    issue_id=issue.issue_id,
                    issue_key=issue.issue_key,
                    title=issue.title,
                    status=issue.status,
                    priority=issue.priority,
                    assignee_id=issue.assignee_id,
                    entered_status_at=entered_at,
                    hours_in_status=hours_in_status,
                    threshold_hours=threshold,
                    excess_hours=excess,
                    reason=reason,
                )
            )

    bottlenecks.sort(key=lambda b: (-b.excess_hours, -b.hours_in_status))

    return BottleneckResponse(
        workspace_id=workspace_id,
        project_id=project_id,
        as_of=now_utc,
        flagged_count=len(bottlenecks),
        evaluated_count=evaluated,
        excluded_incomplete_count=excluded_incomplete,
        bottlenecks=bottlenecks,
        limitations=[],
    )
