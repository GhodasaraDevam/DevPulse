from collections import defaultdict
from datetime import date, datetime, timedelta, timezone
from statistics import median
from typing import Iterable
from uuid import UUID

from analytics.qa_schemas import (
    DefectResolutionTimeStats,
    DefectTrendPoint,
    QaDefectSummaryResponse,
    QaDefectTrendsResponse,
    QaOwnerWorkloadItem,
    QaWorkloadResponse,
)
from db.models import DefectProjection, DefectStatusHistory
from events.schemas import normalize_utc

CLOSED_DISPOSITIONS: frozenset[str] = frozenset({
    "RESOLVED",
    "VERIFIED",
    "CLOSED",
    "NOT_A_BUG",
    "DUPLICATE",
    "CANNOT_REPRODUCE",
    "DEFERRED",
})

AGING_BUCKETS = ("0-2d", "3-7d", "8-14d", "15+d")


def _aging_bucket(age_days: float) -> str:
    if age_days < 3:
        return "0-2d"
    if age_days < 8:
        return "3-7d"
    if age_days < 15:
        return "8-14d"
    return "15+d"


def calculate_qa_defect_summary(
    *,
    workspace_id: UUID,
    project_id: UUID | None,
    defects: Iterable[DefectProjection],
    now: datetime | None = None,
) -> QaDefectSummaryResponse:
    ref_time = normalize_utc(now or datetime.now(timezone.utc))
    active_defects = [d for d in defects if not d.is_archived and d.workspace_id == workspace_id]

    by_status: dict[str, int] = defaultdict(int)
    by_severity: dict[str, int] = defaultdict(int)
    by_priority: dict[str, int] = defaultdict(int)
    aging: dict[str, int] = {k: 0 for k in AGING_BUCKETS}

    open_count = 0
    resolved_or_closed = 0
    reopened_defects = 0
    total_reopen_events = 0
    verification_backlog = 0
    pending_review = 0
    resolution_hours: list[float] = []

    for d in active_defects:
        status_val = d.status or "UNKNOWN"
        by_status[status_val] += 1
        if d.severity:
            by_severity[d.severity] += 1
        if d.priority:
            by_priority[d.priority] += 1

        if status_val == "RESOLVED":
            verification_backlog += 1
        elif status_val == "PENDING_QA_REVIEW":
            pending_review += 1

        if status_val in CLOSED_DISPOSITIONS:
            resolved_or_closed += 1
        else:
            open_count += 1
            if d.created_at is not None:
                age_days = max(0.0, (ref_time - normalize_utc(d.created_at)).total_seconds() / 86400.0)
                aging[_aging_bucket(age_days)] += 1

        if (d.reopen_count or 0) > 0:
            reopened_defects += 1
            total_reopen_events += int(d.reopen_count)

        if d.created_at is not None and d.resolved_at is not None:
            hours = (normalize_utc(d.resolved_at) - normalize_utc(d.created_at)).total_seconds() / 3600.0
            if hours >= 0:
                resolution_hours.append(hours)

    total = len(active_defects)
    reopen_rate = round(reopened_defects / total, 4) if total > 0 else 0.0

    if resolution_hours:
        res_stats = DefectResolutionTimeStats(
            resolved_count=len(resolution_hours),
            average_hours=round(sum(resolution_hours) / len(resolution_hours), 2),
            median_hours=round(float(median(resolution_hours)), 2),
            min_hours=round(min(resolution_hours), 2),
            max_hours=round(max(resolution_hours), 2),
        )
    else:
        res_stats = DefectResolutionTimeStats(resolved_count=0)

    return QaDefectSummaryResponse(
        workspace_id=workspace_id,
        project_id=project_id,
        as_of=ref_time,
        total_defects=total,
        open_defects=open_count,
        resolved_or_closed_defects=resolved_or_closed,
        by_status=dict(sorted(by_status.items())),
        by_severity=dict(sorted(by_severity.items())),
        by_priority=dict(sorted(by_priority.items())),
        aging_buckets=aging,
        reopened_defects_count=reopened_defects,
        total_reopen_events=total_reopen_events,
        reopen_rate=reopen_rate,
        resolution_time=res_stats,
        verification_backlog_count=verification_backlog,
        pending_qa_review_count=pending_review,
    )


def calculate_qa_defect_trends(
    *,
    workspace_id: UUID,
    project_id: UUID | None,
    defects: Iterable[DefectProjection],
    history: Iterable[DefectStatusHistory],
    start_date: date,
    end_date: date,
) -> QaDefectTrendsResponse:
    active_ids = {
        d.defect_id for d in defects if not d.is_archived and d.workspace_id == workspace_id
    }
    created_by_day: dict[date, int] = defaultdict(int)
    resolved_by_day: dict[date, int] = defaultdict(int)
    closed_by_day: dict[date, int] = defaultdict(int)

    for d in defects:
        if d.is_archived or d.workspace_id != workspace_id or d.created_at is None:
            continue
        day = normalize_utc(d.created_at).date()
        if start_date <= day <= end_date:
            created_by_day[day] += 1

    for h in history:
        if h.workspace_id != workspace_id or h.defect_id not in active_ids:
            continue
        day = normalize_utc(h.occurred_at).date()
        if not (start_date <= day <= end_date):
            continue
        if h.to_status == "RESOLVED":
            resolved_by_day[day] += 1
        elif h.to_status == "CLOSED":
            closed_by_day[day] += 1

    points: list[DefectTrendPoint] = []
    cur = start_date
    total_created = 0
    total_resolved = 0
    total_closed = 0
    while cur <= end_date:
        c = created_by_day.get(cur, 0)
        r = resolved_by_day.get(cur, 0)
        cl = closed_by_day.get(cur, 0)
        points.append(DefectTrendPoint(date=cur, created_count=c, resolved_count=r, closed_count=cl))
        total_created += c
        total_resolved += r
        total_closed += cl
        cur += timedelta(days=1)

    return QaDefectTrendsResponse(
        workspace_id=workspace_id,
        project_id=project_id,
        start_date=start_date,
        end_date=end_date,
        total_created=total_created,
        total_resolved=total_resolved,
        total_closed=total_closed,
        points=points,
    )


def calculate_qa_workload(
    *,
    workspace_id: UUID,
    project_id: UUID | None,
    defects: Iterable[DefectProjection],
) -> QaWorkloadResponse:
    active_defects = [d for d in defects if not d.is_archived and d.workspace_id == workspace_id]

    buckets: dict[UUID | None, list[int]] = defaultdict(lambda: [0, 0, 0, 0])
    total_backlog = 0
    total_pending = 0
    unassigned_qa = 0

    for d in active_defects:
        owner = d.qa_owner_id
        if owner is None:
            unassigned_qa += 1
        stats = buckets[owner]
        stats[0] += 1
        st = d.status or ""
        if st not in CLOSED_DISPOSITIONS:
            stats[1] += 1
        if st == "PENDING_QA_REVIEW":
            stats[2] += 1
            total_pending += 1
        if st == "RESOLVED":
            stats[3] += 1
            total_backlog += 1

    members = [
        QaOwnerWorkloadItem(
            qa_owner_id=owner_id,
            total_defects=vals[0],
            open_defects=vals[1],
            pending_qa_review=vals[2],
            awaiting_verification=vals[3],
        )
        for owner_id, vals in buckets.items()
    ]
    members.sort(key=lambda m: (-m.awaiting_verification, -m.pending_qa_review, -m.open_defects, str(m.qa_owner_id or "")))

    return QaWorkloadResponse(
        workspace_id=workspace_id,
        project_id=project_id,
        total_verification_backlog=total_backlog,
        total_pending_qa_review=total_pending,
        unassigned_qa_count=unassigned_qa,
        members=members,
    )
