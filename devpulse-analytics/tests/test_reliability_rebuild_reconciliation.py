import asyncio
import json
from datetime import datetime, timedelta, timezone
from pathlib import Path
from typing import Any
from uuid import UUID, uuid4

import pytest
from fastapi.testclient import TestClient
from sqlalchemy import select, text

from core.config import Settings
from core.metrics import AnalyticsMetrics
from core.security import WorkspaceAccessVerifier, get_workspace_access_verifier
from db.base import Base
from db.models import (
    IssueProjection,
    IssueStatusHistory,
    ProcessedEvent,
    ProjectProjection,
    RebuildRun,
    SprintIssueProjection,
    SprintProjection,
    WorkspaceProjection,
)
from db.session import DatabaseManager
from events.processor import DomainEventProcessor, UnsupportedEventVersionError
from events.schemas import DomainEventEnvelope
from main import create_app
from services.rebuild_service import (
    AnalyticsRebuildService,
    RebuildConflictError,
    RebuildNotFoundError,
)
from services.reconciliation_service import AnalyticsReconciliationService
from tests.conftest import make_jwt_token
from tests.test_rabbitmq_consumer import FakeIncomingMessage


async def _create_primary_tables(manager: DatabaseManager) -> None:
    async with manager.primary_engine.begin() as conn:
        await conn.execute(
            text(
                """
                CREATE TABLE IF NOT EXISTS workspaces (
                    id TEXT PRIMARY KEY,
                    name TEXT NOT NULL,
                    slug TEXT NOT NULL,
                    created_at TIMESTAMP NOT NULL,
                    updated_at TIMESTAMP NOT NULL
                )
                """
            )
        )
        await conn.execute(
            text(
                """
                CREATE TABLE IF NOT EXISTS projects (
                    id TEXT PRIMARY KEY,
                    workspace_id TEXT NOT NULL,
                    name TEXT NOT NULL,
                    project_key TEXT NOT NULL,
                    status TEXT NOT NULL,
                    created_at TIMESTAMP NOT NULL,
                    updated_at TIMESTAMP NOT NULL
                )
                """
            )
        )
        await conn.execute(
            text(
                """
                CREATE TABLE IF NOT EXISTS issues (
                    id TEXT PRIMARY KEY,
                    project_id TEXT NOT NULL,
                    issue_key TEXT NOT NULL,
                    title TEXT NOT NULL,
                    issue_type TEXT NOT NULL,
                    status TEXT NOT NULL,
                    priority TEXT NOT NULL,
                    reporter_id TEXT NOT NULL,
                    assignee_id TEXT,
                    created_at TIMESTAMP NOT NULL,
                    updated_at TIMESTAMP NOT NULL
                )
                """
            )
        )
        await conn.execute(
            text(
                """
                CREATE TABLE IF NOT EXISTS issue_activities (
                    id TEXT PRIMARY KEY,
                    issue_id TEXT NOT NULL,
                    activity_type TEXT NOT NULL,
                    created_at TIMESTAMP NOT NULL
                )
                """
            )
        )
        await conn.execute(
            text(
                """
                CREATE TABLE IF NOT EXISTS sprints (
                    id TEXT PRIMARY KEY,
                    project_id TEXT NOT NULL,
                    name TEXT NOT NULL,
                    status TEXT NOT NULL,
                    start_date DATE NOT NULL,
                    end_date DATE NOT NULL,
                    created_at TIMESTAMP NOT NULL,
                    updated_at TIMESTAMP NOT NULL
                )
                """
            )
        )
        await conn.execute(
            text(
                """
                CREATE TABLE IF NOT EXISTS sprint_issues (
                    sprint_id TEXT NOT NULL,
                    issue_id TEXT NOT NULL,
                    added_at TIMESTAMP NOT NULL,
                    PRIMARY KEY (sprint_id, issue_id)
                )
                """
            )
        )


@pytest.fixture
def ops_settings(tmp_path: Path) -> Settings:
    db_file = tmp_path / "ops_analytics.db"
    primary_file = tmp_path / "ops_primary.db"
    return Settings(
        app_env="test",
        database_url=f"sqlite+aiosqlite:///{db_file}",
        primary_database_url=f"sqlite+aiosqlite:///{primary_file}",
        database_schema="analytics",
        rabbitmq_consumer_enabled=False,
        rabbitmq_max_retries=1,
        rabbitmq_retry_backoff_seconds=0.0,
        jwt_secret="devpulse-test-jwt-secret-key-at-least-32-bytes",
        jwt_issuer="devpulse-backend",
        analytics_admin_api_key="test-analytics-admin-secret-key",
        rebuild_default_batch_size=2,
        reconciliation_default_batch_size=50,
        reconciliation_max_mismatches=20,
    )


@pytest.fixture
async def ops_db(ops_settings: Settings) -> DatabaseManager:
    manager = DatabaseManager(ops_settings)
    async with manager.engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    await _create_primary_tables(manager)
    try:
        yield manager
    finally:
        await manager.dispose()


async def _seed_primary_workspace(
    manager: DatabaseManager,
    *,
    ws_id: UUID,
    proj_id: UUID,
    issue_ids: list[UUID],
    sprint_id: UUID | None = None,
    ts: datetime | None = None,
) -> None:
    now = ts or datetime.now(timezone.utc) - timedelta(minutes=10)
    async with manager.primary_session_factory() as session:
        async with session.begin():
            await session.execute(
                text(
                    "INSERT INTO workspaces (id, name, slug, created_at, updated_at) "
                    "VALUES (:id, :name, :slug, :ca, :ua)"
                ),
                {"id": str(ws_id), "name": f"WS-{str(ws_id)[:4]}", "slug": f"ws-{str(ws_id)[:4]}", "ca": now, "ua": now},
            )
            await session.execute(
                text(
                    "INSERT INTO projects (id, workspace_id, name, project_key, status, created_at, updated_at) "
                    "VALUES (:id, :ws, :name, :pk, :st, :ca, :ua)"
                ),
                {"id": str(proj_id), "ws": str(ws_id), "name": "Proj", "pk": f"P{str(proj_id)[:4]}", "st": "ACTIVE", "ca": now, "ua": now},
            )
            for idx, iid in enumerate(issue_ids):
                await session.execute(
                    text(
                        "INSERT INTO issues (id, project_id, issue_key, title, issue_type, status, priority, reporter_id, assignee_id, created_at, updated_at) "
                        "VALUES (:id, :pid, :ik, :t, :it, :st, :pr, :rep, :asg, :ca, :ua)"
                    ),
                    {
                        "id": str(iid),
                        "pid": str(proj_id),
                        "ik": f"PRJ-{idx + 1}",
                        "t": f"Issue {idx + 1}",
                        "it": "TASK",
                        "st": "IN_PROGRESS" if idx % 2 == 0 else "DONE",
                        "pr": "HIGH",
                        "rep": str(ws_id),
                        "asg": str(ws_id),
                        "ca": now,
                        "ua": now,
                    },
                )
            if sprint_id is not None:
                await session.execute(
                    text(
                        "INSERT INTO sprints (id, project_id, name, status, start_date, end_date, created_at, updated_at) "
                        "VALUES (:id, :pid, :name, :st, :sd, :ed, :ca, :ua)"
                    ),
                    {
                        "id": str(sprint_id),
                        "pid": str(proj_id),
                        "name": "Sprint 1",
                        "st": "ACTIVE",
                        "sd": now.date(),
                        "ed": (now + timedelta(days=14)).date(),
                        "ca": now,
                        "ua": now,
                    },
                )
                if issue_ids:
                    await session.execute(
                        text(
                            "INSERT INTO sprint_issues (sprint_id, issue_id, added_at) "
                            "VALUES (:sid, :iid, :at)"
                        ),
                        {"sid": str(sprint_id), "iid": str(issue_ids[0]), "at": now},
                    )


# ---------------------------------------------------------------------------
# 1. Consumer, Versioning, Concurrent Deduplication & Ack Resilience
# ---------------------------------------------------------------------------


async def test_unsupported_event_version_is_dead_lettered_and_counted(
    ops_settings: Settings, ops_db: DatabaseManager
) -> None:
    from consumers.rabbitmq_consumer import RabbitMQAnalyticsConsumer

    metrics = AnalyticsMetrics()
    consumer = RabbitMQAnalyticsConsumer(ops_settings, ops_db, metrics=metrics)
    body = json.dumps(
        {
            "eventId": str(uuid4()),
            "eventType": "ISSUE_CREATED",
            "eventVersion": 99,
            "aggregateType": "issue",
            "aggregateId": str(uuid4()),
            "occurredAt": datetime.now(timezone.utc).isoformat(),
            "payload": {},
        }
    ).encode("utf-8")
    msg = FakeIncomingMessage(body)
    await consumer.handle_message(msg)

    assert msg.rejected is True
    assert msg.requeue is False
    assert msg.acked is False
    snap = metrics.snapshot()
    assert snap["events_invalid_total"]["unsupported_version"] == 1
    assert snap["events_dead_lettered_total"]["unsupported_version"] == 1


async def test_concurrent_duplicate_delivery_is_idempotent(ops_db: DatabaseManager) -> None:
    processor = DomainEventProcessor()
    event_id = uuid4()
    ws_id = uuid4()
    proj_id = uuid4()
    issue_id = uuid4()
    raw = json.dumps(
        {
            "eventId": str(event_id),
            "eventType": "ISSUE_CREATED",
            "eventVersion": 1,
            "aggregateType": "issue",
            "aggregateId": str(issue_id),
            "occurredAt": datetime.now(timezone.utc).isoformat(),
            "payload": {
                "issueId": str(issue_id),
                "workspaceId": str(ws_id),
                "projectId": str(proj_id),
                "issueKey": "DUP-1",
                "title": "Concurrent dup",
                "status": "TODO",
                "priority": "MEDIUM",
            },
        }
    ).encode("utf-8")

    async def run_one():
        async with ops_db.session_factory() as session:
            return await processor.process_raw_bytes(raw, session)

    r1, r2 = await asyncio.gather(run_one(), run_one())
    assert sorted([r1.status, r2.status]) == ["duplicate", "processed"]

    async with ops_db.session_factory() as session:
        hist_count = len(list(await session.scalars(select(IssueStatusHistory))))
        assert hist_count == 1


# ---------------------------------------------------------------------------
# 2. Safe Rebuild: Batching, Failure Isolation, Concurrency, Live Event Safety
# ---------------------------------------------------------------------------


async def test_rebuild_full_multi_workspace_batched_and_preserves_history(
    ops_settings: Settings, ops_db: DatabaseManager
) -> None:
    ws1, p1 = uuid4(), uuid4()
    ws2, p2 = uuid4(), uuid4()
    s1 = uuid4()
    issues1 = [uuid4() for _ in range(5)]
    issues2 = [uuid4() for _ in range(2)]
    await _seed_primary_workspace(ops_db, ws_id=ws1, proj_id=p1, issue_ids=issues1, sprint_id=s1)
    await _seed_primary_workspace(ops_db, ws_id=ws2, proj_id=p2, issue_ids=issues2)

    # Seed a historical row in analytics that cannot be reconstructed from current state
    async with ops_db.session_factory() as session:
        async with session.begin():
            session.add(
                IssueStatusHistory(
                    event_id=uuid4(),
                    issue_id=issues1[0],
                    workspace_id=ws1,
                    project_id=p1,
                    from_status="TODO",
                    to_status="IN_PROGRESS",
                    occurred_at=datetime.now(timezone.utc) - timedelta(days=1),
                )
            )

    svc = AnalyticsRebuildService(ops_settings, ops_db)
    run = await svc.start_rebuild(batch_size=2, triggered_by="test-admin")
    assert run.status == "COMPLETED"
    assert run.workspaces_processed == 2
    assert run.projects_processed == 2
    assert run.issues_processed == 7
    assert run.sprints_processed == 1
    assert run.sprint_issues_processed == 1

    # Running again is idempotent
    run2 = await svc.start_rebuild(batch_size=2, triggered_by="test-admin")
    assert run2.status == "COMPLETED"

    async with ops_db.session_factory() as session:
        assert len(list(await session.scalars(select(IssueProjection)))) == 7
        assert len(list(await session.scalars(select(SprintIssueProjection)))) == 1
        # History was preserved untouched
        assert len(list(await session.scalars(select(IssueStatusHistory)))) == 1


async def test_rebuild_empty_source_completes_cleanly(
    ops_settings: Settings, ops_db: DatabaseManager
) -> None:
    svc = AnalyticsRebuildService(ops_settings, ops_db)
    run = await svc.start_rebuild(triggered_by="test-admin")
    assert run.status == "COMPLETED"
    assert run.issues_processed == 0


async def test_rebuild_failure_preserves_live_projections_and_retry_succeeds(
    ops_settings: Settings, ops_db: DatabaseManager
) -> None:
    ws_id, p_id, i_id = uuid4(), uuid4(), uuid4()
    await _seed_primary_workspace(ops_db, ws_id=ws_id, proj_id=p_id, issue_ids=[i_id])

    # Pre-existing live projection that must NOT be corrupted by a failed rebuild
    existing_issue = uuid4()
    async with ops_db.session_factory() as session:
        async with session.begin():
            session.add(
                IssueProjection(
                    issue_id=existing_issue,
                    workspace_id=ws_id,
                    project_id=p_id,
                    status="TODO",
                    last_event_at=datetime.now(timezone.utc),
                )
            )

    svc = AnalyticsRebuildService(ops_settings, ops_db)

    def fail_midway(_run_id: UUID, _wm: datetime) -> None:
        raise RuntimeError("Simulated mid-rebuild failure")

    with pytest.raises(RuntimeError, match="Simulated mid-rebuild failure"):
        await svc.start_rebuild(triggered_by="test-admin", before_cutover_hook=fail_midway)

    runs = await svc.list_runs()
    assert len(runs) == 1
    assert runs[0].status == "FAILED"
    assert "Simulated mid-rebuild failure" in (runs[0].last_error or "")

    # Live projection remained intact
    async with ops_db.session_factory() as session:
        assert await session.get(IssueProjection, existing_issue) is not None
        assert await session.get(IssueProjection, i_id) is None

    # Retry succeeds and marks old non-existent issue deleted while adding authoritative issue
    retried = await svc.retry_rebuild(runs[0].id, triggered_by="test-admin")
    assert retried.status == "COMPLETED"
    async with ops_db.session_factory() as session:
        assert await session.get(IssueProjection, i_id) is not None
        old = await session.get(IssueProjection, existing_issue)
        assert old is not None and old.is_deleted is True

    # Retrying a COMPLETED run is rejected
    with pytest.raises(RebuildConflictError):
        await svc.retry_rebuild(retried.id)


async def test_concurrent_rebuild_is_rejected(
    ops_settings: Settings, ops_db: DatabaseManager
) -> None:
    ws_id, p_id, i_id = uuid4(), uuid4(), uuid4()
    await _seed_primary_workspace(ops_db, ws_id=ws_id, proj_id=p_id, issue_ids=[i_id])

    svc = AnalyticsRebuildService(ops_settings, ops_db)
    entered_hook = asyncio.Event()
    release_hook = asyncio.Event()

    async def pause_before_cutover(_run_id: UUID, _wm: datetime) -> None:
        entered_hook.set()
        await release_hook.wait()

    t1 = asyncio.create_task(svc.start_rebuild(before_cutover_hook=pause_before_cutover))
    await asyncio.wait_for(entered_hook.wait(), timeout=5.0)

    with pytest.raises(RebuildConflictError):
        await svc.start_rebuild()

    release_hook.set()
    run1 = await t1
    assert run1.status == "COMPLETED"


async def test_live_event_after_watermark_is_not_overwritten_by_rebuild(
    ops_settings: Settings, ops_db: DatabaseManager
) -> None:
    ws_id, p_id, i_id = uuid4(), uuid4(), uuid4()
    old_ts = datetime.now(timezone.utc) - timedelta(minutes=10)
    await _seed_primary_workspace(ops_db, ws_id=ws_id, proj_id=p_id, issue_ids=[i_id], ts=old_ts)

    cutover_lock = asyncio.Lock()
    svc = AnalyticsRebuildService(ops_settings, ops_db, cutover_lock=cutover_lock)
    processor = DomainEventProcessor(cutover_lock=cutover_lock)

    async def apply_newer_live_event(_run_id: UUID, watermark: datetime) -> None:
        newer_ts = watermark + timedelta(seconds=5)
        env = DomainEventEnvelope(
            eventId=uuid4(),
            eventType="ISSUE_STATUS_CHANGED",
            eventVersion=1,
            aggregateType="issue",
            aggregateId=i_id,
            occurredAt=newer_ts,
            payload={
                "issueId": str(i_id),
                "workspaceId": str(ws_id),
                "projectId": str(p_id),
                "fromStatus": "IN_PROGRESS",
                "toStatus": "DONE",
            },
        )
        async with ops_db.session_factory() as session:
            await processor.process_envelope(env, session)

    run = await svc.start_rebuild(before_cutover_hook=apply_newer_live_event)
    assert run.status == "COMPLETED"

    async with ops_db.session_factory() as session:
        issue = await session.get(IssueProjection, i_id)
        assert issue is not None
        assert issue.status == "DONE"


# ---------------------------------------------------------------------------
# 3. Reconciliation & Drift Detection
# ---------------------------------------------------------------------------


async def test_reconciliation_detects_missing_mismatch_orphan_and_respects_isolation(
    ops_settings: Settings, ops_db: DatabaseManager
) -> None:
    ws1, p1, i1_match, i1_missing = uuid4(), uuid4(), uuid4(), uuid4()
    ws2, p2, i2_missing = uuid4(), uuid4(), uuid4()
    await _seed_primary_workspace(ops_db, ws_id=ws1, proj_id=p1, issue_ids=[i1_match, i1_missing])
    await _seed_primary_workspace(ops_db, ws_id=ws2, proj_id=p2, issue_ids=[i2_missing])

    # Rebuild ws1 only, then inject mismatch + orphan in ws1
    rebuild_svc = AnalyticsRebuildService(ops_settings, ops_db)
    await rebuild_svc.start_rebuild(workspace_id=ws1)

    rec_svc = AnalyticsReconciliationService(ops_settings, ops_db)
    clean_report = await rec_svc.reconcile(workspace_id=ws1)
    assert clean_report.scan_status == "COMPLETED"
    assert clean_report.total_discrepancies == 0

    orphan_issue = uuid4()
    async with ops_db.session_factory() as session:
        async with session.begin():
            i_row = await session.get(IssueProjection, i1_match)
            assert i_row is not None
            i_row.status = "CANCELLED"  # mismatch vs primary IN_PROGRESS
            missing_row = await session.get(IssueProjection, i1_missing)
            assert missing_row is not None
            await session.delete(missing_row)
            session.add(
                IssueProjection(
                    issue_id=orphan_issue,
                    workspace_id=ws1,
                    project_id=p1,
                    status="TODO",
                    last_event_at=datetime.now(timezone.utc),
                )
            )

    ws1_report = await rec_svc.reconcile(workspace_id=ws1)
    assert ws1_report.scan_status == "COMPLETED"
    kinds = {d["kind"] for d in ws1_report.discrepancies}
    assert {"field_mismatch", "missing_projection", "orphaned_projection", "aggregate_mismatch"}.issubset(kinds)
    # Workspace 2 was NOT leaked into ws1 report
    assert all(d["workspace_id"] in (str(ws1), None) for d in ws1_report.discrepancies)

    # Bounded scan truncates at max_mismatches=1
    bounded_report = await rec_svc.reconcile(workspace_id=ws1, max_mismatches=1)
    assert bounded_report.scan_status == "INCOMPLETE_BOUNDED"
    assert bounded_report.total_discrepancies == 1


# ---------------------------------------------------------------------------
# 4. Operational API, Auth, Liveness/Readiness & Metrics
# ---------------------------------------------------------------------------


async def test_operational_endpoints_auth_health_and_metrics(
    ops_settings: Settings, ops_db: DatabaseManager
) -> None:
    ws_id, p_id, i_id = uuid4(), uuid4(), uuid4()
    await _seed_primary_workspace(ops_db, ws_id=ws_id, proj_id=p_id, issue_ids=[i_id])

    class AllowMemberVerifier(WorkspaceAccessVerifier):
        async def verify_workspace_membership(self, workspace_id, user, raw_token) -> None:
            return None

    app = create_app(settings=ops_settings, db_manager=ops_db)
    app.dependency_overrides[get_workspace_access_verifier] = lambda: AllowMemberVerifier()

    with TestClient(app) as client:
        # Liveness & readiness & metrics
        assert client.get("/health/live").status_code == 200
        assert client.get("/health/ready").status_code == 200
        m = client.get("/metrics")
        assert m.status_code == 200
        assert "devpulse_analytics_events_consumed_total" in m.text

        # Admin endpoints reject missing/wrong key
        assert client.post("/api/v1/analytics/admin/rebuilds").status_code == 403
        assert (
            client.post(
                "/api/v1/analytics/admin/rebuilds",
                headers={"X-Analytics-Admin-Key": "wrong-key"},
            ).status_code
            == 403
        )

        # Admin rebuild succeeds
        resp = client.post(
            "/api/v1/analytics/admin/rebuilds",
            json={"workspace_id": str(ws_id), "batch_size": 2},
            headers={"X-Analytics-Admin-Key": "test-analytics-admin-secret-key"},
        )
        assert resp.status_code == 200
        run_data = resp.json()
        assert run_data["status"] == "COMPLETED"
        assert run_data["issues_processed"] == 1

        # Inspect rebuild status
        status_resp = client.get(
            f"/api/v1/analytics/admin/rebuilds/{run_data['id']}",
            headers={"X-Analytics-Admin-Key": "test-analytics-admin-secret-key"},
        )
        assert status_resp.status_code == 200

        # Workspace-scoped reconciliation requires JWT
        assert client.get(f"/api/v1/analytics/workspaces/{ws_id}/reconciliation").status_code == 401
        token = make_jwt_token()
        rec_resp = client.get(
            f"/api/v1/analytics/workspaces/{ws_id}/reconciliation",
            headers={"Authorization": f"Bearer {token}"},
        )
        assert rec_resp.status_code == 200
        assert rec_resp.json()["total_discrepancies"] == 0
