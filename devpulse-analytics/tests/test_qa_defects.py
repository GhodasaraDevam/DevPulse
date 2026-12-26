from datetime import date, datetime, timedelta, timezone
from uuid import uuid4

import pytest

from analytics.qa_calculator import (
    calculate_qa_defect_summary,
    calculate_qa_defect_trends,
    calculate_qa_workload,
)
from db.models import DefectProjection, DefectStatusHistory


def _defect(
    ws_id,
    proj_id,
    *,
    status="NEW",
    severity="MAJOR",
    priority="HIGH",
    reopen_count=0,
    qa_owner_id=None,
    archived=False,
    created_at=None,
    resolved_at=None,
):
    now = datetime(2026, 12, 26, 12, 0, tzinfo=timezone.utc)
    return DefectProjection(
        defect_id=uuid4(),
        workspace_id=ws_id,
        project_id=proj_id,
        defect_key="PRJ-DEF-1",
        status=status,
        severity=severity,
        priority=priority,
        reopen_count=reopen_count,
        qa_owner_id=qa_owner_id,
        is_archived=archived,
        created_at=created_at or now,
        resolved_at=resolved_at,
        last_event_at=now,
    )


def test_qa_summary_counts_aging_reopen_rate_resolution_and_workspace_isolation():
    ws_a = uuid4()
    ws_b = uuid4()
    proj_a = uuid4()
    now = datetime(2026, 12, 26, 12, 0, tzinfo=timezone.utc)

    d1 = _defect(ws_a, proj_a, status="NEW", severity="BLOCKER", priority="CRITICAL",
                 created_at=now - timedelta(days=1))
    d2 = _defect(ws_a, proj_a, status="PENDING_QA_REVIEW", severity="MAJOR", priority="HIGH",
                 created_at=now - timedelta(days=5))
    d3 = _defect(ws_a, proj_a, status="RESOLVED", severity="MINOR", priority="MEDIUM",
                 reopen_count=2, created_at=now - timedelta(days=10),
                 resolved_at=now - timedelta(days=9, hours=12))  # 12h resolution
    d4 = _defect(ws_a, proj_a, status="CLOSED", severity="MAJOR", priority="LOW",
                 created_at=now - timedelta(days=20),
                 resolved_at=now - timedelta(days=18))  # 48h resolution
    d_archived = _defect(ws_a, proj_a, status="NEW", severity="BLOCKER", archived=True)
    d_other_ws = _defect(ws_b, uuid4(), status="NEW", severity="TRIVIAL")

    summary = calculate_qa_defect_summary(
        workspace_id=ws_a,
        project_id=proj_a,
        defects=[d1, d2, d3, d4, d_archived, d_other_ws],
        now=now,
    )

    assert summary.total_defects == 4
    assert summary.open_defects == 2
    assert summary.resolved_or_closed_defects == 2
    assert summary.verification_backlog_count == 1
    assert summary.pending_qa_review_count == 1
    assert summary.reopened_defects_count == 1
    assert summary.total_reopen_events == 2
    assert summary.reopen_rate == 0.25
    assert summary.aging_buckets == {"0-2d": 1, "3-7d": 1, "8-14d": 0, "15+d": 0}
    assert summary.resolution_time.resolved_count == 2
    assert summary.resolution_time.average_hours == 30.0
    assert summary.resolution_time.median_hours == 30.0
    assert summary.by_severity == {"BLOCKER": 1, "MAJOR": 2, "MINOR": 1}
    assert summary.by_priority == {"CRITICAL": 1, "HIGH": 1, "LOW": 1, "MEDIUM": 1}


def test_qa_trends_respects_utc_date_boundaries_and_excludes_archived():
    ws = uuid4()
    proj = uuid4()
    day1 = datetime(2026, 12, 24, 10, 0, tzinfo=timezone.utc)
    day2 = datetime(2026, 12, 25, 23, 59, tzinfo=timezone.utc)
    outside = datetime(2026, 12, 26, 0, 0, tzinfo=timezone.utc)

    d1 = _defect(ws, proj, status="CLOSED", created_at=day1)
    d_arch = _defect(ws, proj, status="CLOSED", created_at=day1, archived=True)

    history = [
        DefectStatusHistory(
            event_id=uuid4(), defect_id=d1.defect_id, workspace_id=ws, project_id=proj,
            from_status="IN_PROGRESS", to_status="RESOLVED", occurred_at=day2,
        ),
        DefectStatusHistory(
            event_id=uuid4(), defect_id=d1.defect_id, workspace_id=ws, project_id=proj,
            from_status="VERIFIED", to_status="CLOSED", occurred_at=outside,
        ),
        DefectStatusHistory(
            event_id=uuid4(), defect_id=d_arch.defect_id, workspace_id=ws, project_id=proj,
            from_status="IN_PROGRESS", to_status="RESOLVED", occurred_at=day2,
        ),
    ]

    trends = calculate_qa_defect_trends(
        workspace_id=ws,
        project_id=proj,
        defects=[d1, d_arch],
        history=history,
        start_date=date(2026, 12, 24),
        end_date=date(2026, 12, 25),
    )

    assert trends.total_created == 1
    assert trends.total_resolved == 1
    assert trends.total_closed == 0
    assert len(trends.points) == 2


def test_qa_workload_groups_by_owner_and_counts_unassigned():
    ws = uuid4()
    proj = uuid4()
    qa1 = uuid4()
    qa2 = uuid4()

    defects = [
        _defect(ws, proj, status="RESOLVED", qa_owner_id=qa1),
        _defect(ws, proj, status="PENDING_QA_REVIEW", qa_owner_id=qa1),
        _defect(ws, proj, status="RESOLVED", qa_owner_id=qa2),
        _defect(ws, proj, status="NEW", qa_owner_id=None),
    ]

    wl = calculate_qa_workload(workspace_id=ws, project_id=proj, defects=defects)

    assert wl.total_verification_backlog == 2
    assert wl.total_pending_qa_review == 1
    assert wl.unassigned_qa_count == 1
    assert wl.members[0].qa_owner_id == qa1
    assert wl.members[0].awaiting_verification == 1
    assert wl.members[0].pending_qa_review == 1
