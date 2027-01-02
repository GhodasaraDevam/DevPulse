import asyncio
import json
from datetime import datetime, timedelta, timezone
from pathlib import Path
from uuid import UUID, uuid4

import pytest
from fastapi.testclient import TestClient
from sqlalchemy import select, text

from core.config import Settings
from core.security import WorkspaceAccessVerifier, get_workspace_access_verifier
from db.base import Base
from db.models import (
    DefectProjection,
    DefectStatusHistory,
    ProcessedEvent,
)
from db.session import DatabaseManager
from events.processor import DomainEventProcessor
from events.schemas import DomainEventEnvelope
from main import create_app
from services.rebuild_service import AnalyticsRebuildService, RebuildConflictError
from services.reconciliation_service import AnalyticsReconciliationService
from tests.conftest import make_jwt_token


async def _create_primary_schema(manager: DatabaseManager) -> None:
    async with manager.primary_engine.begin() as conn:
        for ddl in (
            """
            CREATE TABLE IF NOT EXISTS workspaces (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                slug TEXT NOT NULL,
                created_at TIMESTAMP NOT NULL,
                updated_at TIMESTAMP NOT NULL
            )
            """,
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
            """,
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
            """,
            """
            CREATE TABLE IF NOT EXISTS issue_activities (
                id TEXT PRIMARY KEY,
                issue_id TEXT NOT NULL,
                activity_type TEXT NOT NULL,
                created_at TIMESTAMP NOT NULL
            )
            """,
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
            """,
            """
            CREATE TABLE IF NOT EXISTS sprint_issues (
                sprint_id TEXT NOT NULL,
                issue_id TEXT NOT NULL,
                added_at TIMESTAMP NOT NULL,
                PRIMARY KEY (sprint_id, issue_id)
            )
            """,
            """
            CREATE TABLE IF NOT EXISTS outbox_events (
                id TEXT PRIMARY KEY,
                aggregate_type TEXT NOT NULL,
                aggregate_id TEXT NOT NULL,
                event_type TEXT NOT NULL,
                occurred_at TIMESTAMP NOT NULL
            )
            """,
            """
            CREATE TABLE IF NOT EXISTS outbox_aggregate_sequences (
                aggregate_type TEXT NOT NULL,
                aggregate_id TEXT NOT NULL,
                last_sequence INTEGER NOT NULL,
                PRIMARY KEY (aggregate_type, aggregate_id)
            )
            """,
            """
            CREATE TABLE IF NOT EXISTS defects (
                id TEXT PRIMARY KEY,
                workspace_id TEXT NOT NULL,
                project_id TEXT NOT NULL,
                defect_key TEXT NOT NULL,
                status TEXT NOT NULL,
                severity TEXT NOT NULL,
                priority TEXT NOT NULL,
                resolution_type TEXT,
                reopen_count INTEGER NOT NULL DEFAULT 0,
                assignee_id TEXT,
                qa_owner_id TEXT,
                is_archived BOOLEAN NOT NULL DEFAULT 0,
                created_at TIMESTAMP NOT NULL,
                resolved_at TIMESTAMP,
                verified_at TIMESTAMP,
                closed_at TIMESTAMP,
                updated_at TIMESTAMP NOT NULL
            )
            """,
            """
            CREATE TABLE IF NOT EXISTS defect_activities (
                id TEXT PRIMARY KEY,
                defect_id TEXT NOT NULL,
                actor_id TEXT,
                actor_role_snapshot TEXT NOT NULL,
                activity_type TEXT NOT NULL,
                field_name TEXT,
                previous_value TEXT,
                new_value TEXT,
                metadata TEXT,
                created_at TIMESTAMP NOT NULL
            )
            """,
        ):
            await conn.execute(text(ddl))


def _make_settings(tmp_path: Path) -> Settings:
    analytics_db = tmp_path / "analytics.db"
    primary_db = tmp_path / "primary.db"
    return Settings(
        app_env="test",
        database_url=f"sqlite+aiosqlite:///{analytics_db}",
        primary_database_url=f"sqlite+aiosqlite:///{primary_db}",
        jwt_secret="dev-test-jwt-secret-key-at-least-32-chars",
        analytics_admin_api_key="test-admin-key-defect-sync",
        rabbitmq_consumer_enabled=False,
    )


async def _setup_env(tmp_path: Path):
    settings = _make_settings(tmp_path)
    manager = DatabaseManager(settings)
    async with manager.engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    await _create_primary_schema(manager)
    return settings, manager


async def _seed_ws_proj(manager: DatabaseManager, ws_id: UUID, proj_id: UUID, now: datetime) -> None:
    async with manager.primary_engine.begin() as conn:
        await conn.execute(
            text(
                "INSERT INTO workspaces (id, name, slug, created_at, updated_at) "
                "VALUES (:id, 'QA WS', 'qa-ws', :ts, :ts)"
            ),
            {"id": str(ws_id), "ts": now},
        )
        await conn.execute(
            text(
                "INSERT INTO projects (id, workspace_id, name, project_key, status, created_at, updated_at) "
                "VALUES (:id, :ws_id, 'QA Proj', 'QA', 'ACTIVE', :ts, :ts)"
            ),
            {"id": str(proj_id), "ws_id": str(ws_id), "ts": now},
        )


async def _insert_defect(
    manager: DatabaseManager,
    *,
    defect_id: UUID,
    ws_id: UUID,
    proj_id: UUID,
    key: str,
    status: str = "NEW",
    severity: str = "MAJOR",
    priority: str = "HIGH",
    resolution_type: str | None = None,
    reopen_count: int = 0,
    assignee_id: UUID | None = None,
    qa_owner_id: UUID | None = None,
    is_archived: bool = False,
    created_at: datetime,
    resolved_at: datetime | None = None,
    verified_at: datetime | None = None,
    closed_at: datetime | None = None,
    updated_at: datetime | None = None,
    sequence: int | None = None,
) -> None:
    async with manager.primary_engine.begin() as conn:
        await conn.execute(
            text(
                "INSERT INTO defects (id, workspace_id, project_id, defect_key, status, severity, "
                "priority, resolution_type, reopen_count, assignee_id, qa_owner_id, is_archived, "
                "created_at, resolved_at, verified_at, closed_at, updated_at) "
                "VALUES (:id, :ws, :proj, :key, :status, :sev, :prio, :res, :reopen, "
                ":assignee, :qa_owner, :arch, :created, :resolved, :verified, :closed, :updated)"
            ),
            {
                "id": str(defect_id),
                "ws": str(ws_id),
                "proj": str(proj_id),
                "key": key,
                "status": status,
                "sev": severity,
                "prio": priority,
                "res": resolution_type,
                "reopen": reopen_count,
                "assignee": str(assignee_id) if assignee_id else None,
                "qa_owner": str(qa_owner_id) if qa_owner_id else None,
                "arch": 1 if is_archived else 0,
                "created": created_at,
                "resolved": resolved_at,
                "verified": verified_at,
                "closed": closed_at,
                "updated": updated_at or created_at,
            },
        )
        if sequence is not None:
            await conn.execute(
                text(
                    "INSERT INTO outbox_aggregate_sequences (aggregate_type, aggregate_id, last_sequence) "
                    "VALUES ('defect', :id, :seq)"
                ),
                {"id": str(defect_id), "seq": sequence},
            )


async def _insert_activity(
    manager: DatabaseManager,
    *,
    activity_id: UUID,
    defect_id: UUID,
    activity_type: str,
    field_name: str | None,
    from_status: str | None = None,
    to_status: str | None = None,
    resolution_type: str | None = None,
    actor_id: UUID | None = None,
    actor_role: str = "QA_LEAD",
    created_at: datetime,
) -> None:
    prev_json = json.dumps({"status": from_status}) if from_status is not None else None
    new_json = json.dumps({"status": to_status}) if to_status is not None else None
    meta: dict[str, str] = {}
    if from_status is not None:
        meta["fromStatus"] = from_status
    if to_status is not None:
        meta["toStatus"] = to_status
    if resolution_type is not None:
        meta["resolutionType"] = resolution_type
    async with manager.primary_engine.begin() as conn:
        await conn.execute(
            text(
                "INSERT INTO defect_activities (id, defect_id, actor_id, actor_role_snapshot, "
                "activity_type, field_name, previous_value, new_value, metadata, created_at) "
                "VALUES (:id, :did, :actor, :role, :atype, :fname, :prev, :new, :meta, :ts)"
            ),
            {
                "id": str(activity_id),
                "did": str(defect_id),
                "actor": str(actor_id) if actor_id else None,
                "role": actor_role,
                "atype": activity_type,
                "fname": field_name,
                "prev": prev_json,
                "new": new_json,
                "meta": json.dumps(meta) if meta else None,
                "ts": created_at,
            },
        )


# ---------------------------------------------------------------------------
# TEST GROUP B — REBUILD
# ---------------------------------------------------------------------------


@pytest.mark.asyncio
async def test_rebuild_defects_multiple_archived_history_and_idempotency(tmp_path: Path):
    settings, manager = await _setup_env(tmp_path)
    try:
        ws_id, proj_id, actor_id = uuid4(), uuid4(), uuid4()
        t0 = datetime(2026, 12, 26, 10, 0, tzinfo=timezone.utc)
        t1 = t0 + timedelta(minutes=10)
        t2 = t0 + timedelta(minutes=20)
        t3 = t0 + timedelta(minutes=30)

        await _seed_ws_proj(manager, ws_id, proj_id, t0)

        d_multi = uuid4()
        d_arch = uuid4()
        d_plain = uuid4()

        await _insert_defect(
            manager,
            defect_id=d_multi,
            ws_id=ws_id,
            proj_id=proj_id,
            key="QA-DEF-1",
            status="CLOSED",
            resolution_type="FIXED",
            created_at=t0,
            resolved_at=t1,
            verified_at=t2,
            closed_at=t3,
            updated_at=t3,
            sequence=4,
        )
        await _insert_defect(
            manager,
            defect_id=d_arch,
            ws_id=ws_id,
            proj_id=proj_id,
            key="QA-DEF-2",
            status="DEFERRED",
            resolution_type="DEFERRED",
            is_archived=True,
            created_at=t0,
            updated_at=t1,
            sequence=3,
        )
        await _insert_defect(
            manager,
            defect_id=d_plain,
            ws_id=ws_id,
            proj_id=proj_id,
            key="QA-DEF-3",
            status="NEW",
            created_at=t0,
            updated_at=t0,
            sequence=1,
        )

        # Non-status activity MUST be ignored
        await _insert_activity(
            manager,
            activity_id=uuid4(),
            defect_id=d_multi,
            activity_type="COMMENT_ADDED",
            field_name=None,
            created_at=t0 + timedelta(minutes=2),
        )
        # Multiple transitions on d_multi using real backend activity types
        a1, a2, a3 = uuid4(), uuid4(), uuid4()
        await _insert_activity(
            manager, activity_id=a1, defect_id=d_multi, activity_type="DEFECT_RESOLVED",
            field_name="status", from_status="IN_PROGRESS", to_status="RESOLVED",
            resolution_type="FIXED", actor_id=actor_id, actor_role="DEVELOPER", created_at=t1,
        )
        await _insert_activity(
            manager, activity_id=a2, defect_id=d_multi, activity_type="DEFECT_VERIFIED",
            field_name="status", from_status="RESOLVED", to_status="VERIFIED",
            actor_id=actor_id, actor_role="QA", created_at=t2,
        )
        await _insert_activity(
            manager, activity_id=a3, defect_id=d_multi, activity_type="DEFECT_CLOSED",
            field_name="status", from_status="VERIFIED", to_status="CLOSED",
            actor_id=actor_id, actor_role="QA_LEAD", created_at=t3,
        )
        # Single transition on archived defect
        a_arch = uuid4()
        await _insert_activity(
            manager, activity_id=a_arch, defect_id=d_arch, activity_type="STATUS_CHANGED",
            field_name="status", from_status="NEW", to_status="DEFERRED",
            resolution_type="DEFERRED", actor_id=actor_id, actor_role="QA_LEAD", created_at=t1,
        )

        rebuild = AnalyticsRebuildService(settings, manager)
        run1 = await rebuild.start_rebuild(workspace_id=ws_id, batch_size=2, triggered_by="test")
        assert run1.status == "COMPLETED"
        assert getattr(run1, "defects_processed") == 3
        assert getattr(run1, "defect_history_processed") == 4

        # Second rebuild must be completely idempotent
        run2 = await rebuild.start_rebuild(workspace_id=ws_id, batch_size=2, triggered_by="test")
        assert run2.status == "COMPLETED"

        async with manager.session_factory() as s:
            defs = list(await s.scalars(select(DefectProjection).order_by(DefectProjection.defect_key.asc())))
            assert len(defs) == 3
            assert defs[0].defect_key == "QA-DEF-1"
            assert defs[0].status == "CLOSED"
            assert defs[0].is_archived is False
            assert defs[0].last_event_sequence == 4

            assert defs[1].defect_key == "QA-DEF-2"
            assert defs[1].status == "DEFERRED"
            assert defs[1].is_archived is True
            assert defs[1].last_event_sequence == 3

            assert defs[2].defect_key == "QA-DEF-3"
            assert defs[2].status == "NEW"

            hist_multi = list(
                await s.scalars(
                    select(DefectStatusHistory)
                    .where(DefectStatusHistory.defect_id == d_multi)
                    .order_by(DefectStatusHistory.occurred_at.asc())
                )
            )
            assert [(h.from_status, h.to_status) for h in hist_multi] == [
                ("IN_PROGRESS", "RESOLVED"),
                ("RESOLVED", "VERIFIED"),
                ("VERIFIED", "CLOSED"),
            ]
            assert [h.event_id for h in hist_multi] == [a1, a2, a3]

            hist_plain = list(
                await s.scalars(select(DefectStatusHistory).where(DefectStatusHistory.defect_id == d_plain))
            )
            assert hist_plain == []

            total_hist = list(await s.scalars(select(DefectStatusHistory)))
            assert len(total_hist) == 4

        # Reconciliation must report zero discrepancies after rebuild
        recon = AnalyticsReconciliationService(settings, manager)
        report = await recon.reconcile(workspace_id=ws_id)
        assert report.scan_status == "COMPLETED"
        assert report.total_discrepancies == 0
        assert report.summary_counts["defect_stats"] == {
            "source_defect_count": 3,
            "projected_defect_count": 3,
            "missing_defects": 0,
            "stale_defects": 0,
            "archive_mismatches": 0,
            "status_mismatches": 0,
            "workspace_mismatches": 0,
            "orphaned_defects": 0,
            "history_mismatches": 0,
        }
    finally:
        await manager.dispose()


@pytest.mark.asyncio
async def test_rebuild_empty_dataset(tmp_path: Path):
    settings, manager = await _setup_env(tmp_path)
    try:
        rebuild = AnalyticsRebuildService(settings, manager)
        run = await rebuild.start_rebuild(triggered_by="test-empty")
        assert run.status == "COMPLETED"
        assert getattr(run, "defects_processed") == 0
        assert getattr(run, "defect_history_processed") == 0

        recon = AnalyticsReconciliationService(settings, manager)
        report = await recon.reconcile()
        assert report.scan_status == "COMPLETED"
        assert report.total_discrepancies == 0
    finally:
        await manager.dispose()


# ---------------------------------------------------------------------------
# TEST GROUP A — RECONCILIATION
# ---------------------------------------------------------------------------


@pytest.mark.asyncio
async def test_reconciliation_detects_all_defect_drift_kinds(tmp_path: Path):
    settings, manager = await _setup_env(tmp_path)
    try:
        ws_id, other_ws, proj_id = uuid4(), uuid4(), uuid4()
        t0 = datetime(2026, 12, 26, 10, 0, tzinfo=timezone.utc)
        t1 = t0 + timedelta(minutes=5)
        await _seed_ws_proj(manager, ws_id, proj_id, t0)

        d_missing = uuid4()
        d_status = uuid4()
        d_archive = uuid4()
        d_ws = uuid4()
        d_hist_missing = uuid4()
        d_hist_dup = uuid4()

        for did, key, st, arch in (
            (d_missing, "QA-DEF-1", "NEW", False),
            (d_status, "QA-DEF-2", "RESOLVED", False),
            (d_archive, "QA-DEF-3", "DEFERRED", True),
            (d_ws, "QA-DEF-4", "NEW", False),
            (d_hist_missing, "QA-DEF-5", "TRIAGED", False),
            (d_hist_dup, "QA-DEF-6", "TRIAGED", False),
        ):
            await _insert_defect(
                manager, defect_id=did, ws_id=ws_id, proj_id=proj_id, key=key,
                status=st, is_archived=arch, created_at=t0, updated_at=t1,
            )

        await _insert_activity(
            manager, activity_id=uuid4(), defect_id=d_hist_missing, activity_type="STATUS_CHANGED",
            field_name="status", from_status="NEW", to_status="TRIAGED", created_at=t1,
        )
        await _insert_activity(
            manager, activity_id=uuid4(), defect_id=d_hist_dup, activity_type="STATUS_CHANGED",
            field_name="status", from_status="NEW", to_status="TRIAGED", created_at=t1,
        )

        # Seed drifted analytics projections
        async with manager.session_factory() as s:
            async with s.begin():
                s.add_all([
                    # d_missing intentionally omitted
                    DefectProjection(
                        defect_id=d_status, workspace_id=ws_id, project_id=proj_id, defect_key="QA-DEF-2",
                        status="NEW", severity="MAJOR", priority="HIGH", is_archived=False, last_event_at=t0,
                    ),
                    DefectProjection(
                        defect_id=d_archive, workspace_id=ws_id, project_id=proj_id, defect_key="QA-DEF-3",
                        status="DEFERRED", severity="MAJOR", priority="HIGH", is_archived=False, last_event_at=t0,
                    ),
                    DefectProjection(
                        defect_id=d_ws, workspace_id=other_ws, project_id=proj_id, defect_key="QA-DEF-4",
                        status="NEW", severity="MAJOR", priority="HIGH", is_archived=False, last_event_at=t0,
                    ),
                    DefectProjection(
                        defect_id=d_hist_missing, workspace_id=ws_id, project_id=proj_id, defect_key="QA-DEF-5",
                        status="TRIAGED", severity="MAJOR", priority="HIGH", is_archived=False, last_event_at=t1,
                    ),
                    DefectProjection(
                        defect_id=d_hist_dup, workspace_id=ws_id, project_id=proj_id, defect_key="QA-DEF-6",
                        status="TRIAGED", severity="MAJOR", priority="HIGH", is_archived=False, last_event_at=t1,
                    ),
                    # Duplicate history rows for d_hist_dup
                    DefectStatusHistory(
                        event_id=uuid4(), defect_id=d_hist_dup, workspace_id=ws_id, project_id=proj_id,
                        from_status="NEW", to_status="TRIAGED", occurred_at=t1,
                    ),
                    DefectStatusHistory(
                        event_id=uuid4(), defect_id=d_hist_dup, workspace_id=ws_id, project_id=proj_id,
                        from_status="NEW", to_status="TRIAGED", occurred_at=t1 + timedelta(seconds=1),
                    ),
                ])

        recon = AnalyticsReconciliationService(settings, manager)
        report = await recon.reconcile(workspace_id=ws_id)
        assert report.scan_status == "COMPLETED"
        stats = report.summary_counts["defect_stats"]
        assert stats["source_defect_count"] == 6
        assert stats["missing_defects"] == 1
        assert stats["workspace_mismatches"] == 1
        assert stats["status_mismatches"] == 1
        assert stats["archive_mismatches"] == 1
        assert stats["history_mismatches"] == 2

        # Repeated reconciliation is safe and read-only
        report2 = await recon.reconcile(workspace_id=ws_id)
        assert report2.total_discrepancies == report.total_discrepancies
    finally:
        await manager.dispose()


# ---------------------------------------------------------------------------
# TEST GROUP C — RELIABILITY, CONCURRENCY, LOCKING & API
# ---------------------------------------------------------------------------


@pytest.mark.asyncio
async def test_rebuild_preserves_post_snapshot_live_defect_event_and_deduplicates(tmp_path: Path):
    settings, manager = await _setup_env(tmp_path)
    cutover_lock = asyncio.Lock()
    try:
        ws_id, proj_id, defect_id = uuid4(), uuid4(), uuid4()
        t0 = datetime(2026, 12, 26, 10, 0, tzinfo=timezone.utc)
        t1 = t0 + timedelta(minutes=5)
        await _seed_ws_proj(manager, ws_id, proj_id, t0)
        await _insert_defect(
            manager, defect_id=defect_id, ws_id=ws_id, proj_id=proj_id,
            key="QA-DEF-10", status="NEW", created_at=t0, updated_at=t0, sequence=1,
        )

        processor = DomainEventProcessor(cutover_lock=cutover_lock)
        live_event_id = uuid4()

        async def _simulate_live_event(_run_id, _watermark):
            # Insert outbox record visible on current connection (not in snapshot)
            async with manager.primary_engine.begin() as conn:
                await conn.execute(
                    text(
                        "INSERT INTO outbox_events (id, aggregate_type, aggregate_id, event_type, occurred_at) "
                        "VALUES (:id, 'defect', :aid, 'DEFECT_STATUS_CHANGED', :ts)"
                    ),
                    {"id": str(live_event_id), "aid": str(defect_id), "ts": t1},
                )
            env = DomainEventEnvelope(
                eventId=live_event_id,
                eventType="DEFECT_STATUS_CHANGED",
                eventVersion=1,
                aggregateType="defect",
                aggregateId=defect_id,
                aggregateSequence=2,
                occurredAt=t1,
                payload={
                    "defectId": str(defect_id),
                    "workspaceId": str(ws_id),
                    "projectId": str(proj_id),
                    "defectKey": "QA-DEF-10",
                    "fromStatus": "NEW",
                    "toStatus": "TRIAGED",
                    "status": "TRIAGED",
                    "severity": "MAJOR",
                    "priority": "HIGH",
                    "archived": False,
                    "reopenCount": 0,
                },
            )
            async with manager.session_factory() as s:
                res = await processor.process_envelope(env, s)
                assert res.status == "processed"
            # Duplicate delivery must be ignored via processed_events
            async with manager.session_factory() as s:
                dup = await processor.process_envelope(env, s)
                assert dup.status == "duplicate"

        rebuild = AnalyticsRebuildService(settings, manager, cutover_lock=cutover_lock)
        run = await rebuild.start_rebuild(
            workspace_id=ws_id,
            after_snapshot_hook=_simulate_live_event,
        )
        assert run.status == "COMPLETED"

        # Live post-snapshot event (seq 2, TRIAGED) MUST NOT be overwritten by older snapshot (seq 1, NEW)
        async with manager.session_factory() as s:
            proj = await s.get(DefectProjection, defect_id)
            assert proj is not None
            assert proj.status == "TRIAGED"
            assert proj.last_event_sequence == 2
            pe = await s.get(ProcessedEvent, live_event_id)
            assert pe is not None
    finally:
        await manager.dispose()


@pytest.mark.asyncio
async def test_rebuild_rollback_on_failure_preserves_existing_defect_projection(tmp_path: Path):
    settings, manager = await _setup_env(tmp_path)
    try:
        ws_id, proj_id, defect_id = uuid4(), uuid4(), uuid4()
        t0 = datetime(2026, 12, 26, 10, 0, tzinfo=timezone.utc)
        await _seed_ws_proj(manager, ws_id, proj_id, t0)
        await _insert_defect(
            manager, defect_id=defect_id, ws_id=ws_id, proj_id=proj_id,
            key="QA-DEF-ROLL", status="IN_PROGRESS", created_at=t0, updated_at=t0,
        )

        async with manager.session_factory() as s:
            async with s.begin():
                s.add(
                    DefectProjection(
                        defect_id=defect_id, workspace_id=ws_id, project_id=proj_id,
                        defect_key="QA-DEF-ROLL", status="NEW", severity="MAJOR",
                        priority="HIGH", is_archived=False, last_event_at=t0,
                    )
                )

        def _boom(_run_id, _watermark):
            raise RuntimeError("simulated cutover failure")

        rebuild = AnalyticsRebuildService(settings, manager)
        with pytest.raises(RuntimeError, match="simulated cutover failure"):
            await rebuild.start_rebuild(workspace_id=ws_id, during_cutover_hook=_boom)

        async with manager.session_factory() as s:
            proj = await s.get(DefectProjection, defect_id)
            assert proj is not None
            assert proj.status == "NEW"
    finally:
        await manager.dispose()


@pytest.mark.asyncio
async def test_operations_api_returns_defect_rebuild_and_reconciliation_fields(tmp_path: Path):
    settings, manager = await _setup_env(tmp_path)
    try:
        ws_id, proj_id, defect_id, user_id = uuid4(), uuid4(), uuid4(), uuid4()
        t0 = datetime(2026, 12, 26, 10, 0, tzinfo=timezone.utc)
        await _seed_ws_proj(manager, ws_id, proj_id, t0)
        await _insert_defect(
            manager, defect_id=defect_id, ws_id=ws_id, proj_id=proj_id,
            key="QA-DEF-API", status="NEW", created_at=t0, updated_at=t0,
        )

        app = create_app(settings=settings)
        app.state.rebuild_service = AnalyticsRebuildService(settings, manager)
        app.state.reconciliation_service = AnalyticsReconciliationService(settings, manager)

        class _AllowVerifier(WorkspaceAccessVerifier):
            async def verify_workspace_membership(self, workspace_id: UUID, user, raw_token: str) -> None:
                return None

        app.dependency_overrides[get_workspace_access_verifier] = lambda: _AllowVerifier()

        with TestClient(app) as client:
            r_reb = client.post(
                "/api/v1/analytics/admin/rebuilds",
                json={"workspace_id": str(ws_id)},
                headers={"X-Analytics-Admin-Key": settings.analytics_admin_api_key},
            )
            assert r_reb.status_code == 200
            body = r_reb.json()
            assert body["defects_processed"] == 1
            assert body["defect_history_processed"] == 0

            token = make_jwt_token(user_id, settings.jwt_secret)
            r_rec = client.get(
                f"/api/v1/analytics/workspaces/{ws_id}/reconciliation",
                headers={"Authorization": f"Bearer {token}"},
            )
            assert r_rec.status_code == 200
            rec_body = r_rec.json()
            assert rec_body["total_discrepancies"] == 0
            assert rec_body["summary_counts"]["defect_stats"]["source_defect_count"] == 1
            assert rec_body["summary_counts"]["defect_stats"]["projected_defect_count"] == 1
    finally:
        await manager.dispose()


@pytest.mark.asyncio
async def test_reconciliation_and_rebuild_handle_orphaned_projections_and_workspace_isolation(tmp_path: Path):
    settings, manager = await _setup_env(tmp_path)
    try:
        ws_a, ws_b, proj_a, proj_b = uuid4(), uuid4(), uuid4(), uuid4()
        t0 = datetime(2026, 12, 26, 10, 0, tzinfo=timezone.utc)
        await _seed_ws_proj(manager, ws_a, proj_a, t0)
        await _seed_ws_proj(manager, ws_b, proj_b, t0)

        d_orphan = uuid4()
        d_other_ws = uuid4()
        await _insert_defect(
            manager, defect_id=d_other_ws, ws_id=ws_b, proj_id=proj_b,
            key="WSB-DEF-1", status="NEW", created_at=t0, updated_at=t0,
        )

        # Seed an orphan in ws_a and a valid projection in ws_b
        async with manager.session_factory() as s:
            async with s.begin():
                s.add_all([
                    DefectProjection(
                        defect_id=d_orphan, workspace_id=ws_a, project_id=proj_a,
                        defect_key="WSA-ORPHAN", status="NEW", severity="MAJOR",
                        priority="HIGH", is_archived=False, last_event_at=t0,
                    ),
                    DefectStatusHistory(
                        event_id=uuid4(), defect_id=d_orphan, workspace_id=ws_a,
                        project_id=proj_a, from_status="NEW", to_status="TRIAGED", occurred_at=t0,
                    ),
                    DefectProjection(
                        defect_id=d_other_ws, workspace_id=ws_b, project_id=proj_b,
                        defect_key="WSB-DEF-1", status="NEW", severity="MAJOR",
                        priority="HIGH", is_archived=False, last_event_at=t0,
                    ),
                ])

        recon = AnalyticsReconciliationService(settings, manager)
        report = await recon.reconcile(workspace_id=ws_a)
        assert report.summary_counts["defect_stats"]["orphaned_defects"] == 1
        assert report.summary_counts["defect_stats"]["history_mismatches"] == 1

        # Rebuilding ws_a removes orphan in ws_a WITHOUT touching ws_b
        rebuild = AnalyticsRebuildService(settings, manager)
        run = await rebuild.start_rebuild(workspace_id=ws_a, triggered_by="test-orphan")
        assert run.status == "COMPLETED"

        async with manager.session_factory() as s:
            assert await s.get(DefectProjection, d_orphan) is None
            assert list(await s.scalars(select(DefectStatusHistory).where(DefectStatusHistory.defect_id == d_orphan))) == []
            wsb_proj = await s.get(DefectProjection, d_other_ws)
            assert wsb_proj is not None
            assert wsb_proj.workspace_id == ws_b
    finally:
        await manager.dispose()


@pytest.mark.asyncio
async def test_rebuild_same_timestamp_ordering_and_malformed_activity_metadata(tmp_path: Path):
    settings, manager = await _setup_env(tmp_path)
    try:
        ws_id, proj_id, defect_id = uuid4(), uuid4(), uuid4()
        t0 = datetime(2026, 12, 26, 10, 0, tzinfo=timezone.utc)
        await _seed_ws_proj(manager, ws_id, proj_id, t0)
        await _insert_defect(
            manager, defect_id=defect_id, ws_id=ws_id, proj_id=proj_id,
            key="QA-DEF-ORDER", status="IN_PROGRESS",
            resolution_type=None, assignee_id=None, qa_owner_id=None,
            created_at=t0, updated_at=t0,
        )

        # Two status transitions with identical created_at ordered deterministically by id ASC
        id_low = UUID("00000000-0000-0000-0000-000000000001")
        id_high = UUID("00000000-0000-0000-0000-000000000002")
        await _insert_activity(
            manager, activity_id=id_high, defect_id=defect_id, activity_type="STATUS_CHANGED",
            field_name="status", from_status="TRIAGED", to_status="IN_PROGRESS", created_at=t0,
        )
        await _insert_activity(
            manager, activity_id=id_low, defect_id=defect_id, activity_type="STATUS_CHANGED",
            field_name="status", from_status="NEW", to_status="TRIAGED", created_at=t0,
        )
        # Malformed activity with field_name='status' and broken JSON must be skipped safely
        async with manager.primary_engine.begin() as conn:
            await conn.execute(
                text(
                    "INSERT INTO defect_activities (id, defect_id, actor_id, actor_role_snapshot, "
                    "activity_type, field_name, previous_value, new_value, metadata, created_at) "
                    "VALUES (:id, :did, NULL, 'QA', 'STATUS_CHANGED', 'status', '{bad', '{bad', NULL, :ts)"
                ),
                {"id": str(uuid4()), "did": str(defect_id), "ts": t0},
            )

        rebuild = AnalyticsRebuildService(settings, manager)
        run = await rebuild.start_rebuild(workspace_id=ws_id, triggered_by="test-order")
        assert run.status == "COMPLETED"
        assert getattr(run, "defect_history_processed") == 2

        async with manager.session_factory() as s:
            proj = await s.get(DefectProjection, defect_id)
            assert proj is not None
            assert proj.resolution_type is None
            assert proj.assignee_id is None
            assert proj.qa_owner_id is None
            hist = list(
                await s.scalars(
                    select(DefectStatusHistory)
                    .where(DefectStatusHistory.defect_id == defect_id)
                    .order_by(DefectStatusHistory.occurred_at.asc(), DefectStatusHistory.id.asc())
                )
            )
            assert [(h.event_id, h.from_status, h.to_status) for h in hist] == [
                (id_low, "NEW", "TRIAGED"),
                (id_high, "TRIAGED", "IN_PROGRESS"),
            ]
    finally:
        await manager.dispose()


@pytest.mark.asyncio
async def test_operations_api_list_and_get_rebuilds_serialize_optional_defect_fields(tmp_path: Path):
    settings, manager = await _setup_env(tmp_path)
    try:
        ws_id, proj_id, defect_id = uuid4(), uuid4(), uuid4()
        t0 = datetime(2026, 12, 26, 10, 0, tzinfo=timezone.utc)
        await _seed_ws_proj(manager, ws_id, proj_id, t0)
        await _insert_defect(
            manager, defect_id=defect_id, ws_id=ws_id, proj_id=proj_id,
            key="QA-DEF-SER", status="NEW", created_at=t0, updated_at=t0,
        )

        app = create_app(settings=settings)
        app.state.rebuild_service = AnalyticsRebuildService(settings, manager)

        with TestClient(app) as client:
            hdr = {"X-Analytics-Admin-Key": settings.analytics_admin_api_key}
            post_res = client.post("/api/v1/analytics/admin/rebuilds", json={"workspace_id": str(ws_id)}, headers=hdr)
            assert post_res.status_code == 200
            run_id = post_res.json()["id"]
            assert post_res.json()["defects_processed"] == 1

            # GET /admin/rebuilds and GET /admin/rebuilds/{id} load from DB without error
            list_res = client.get("/api/v1/analytics/admin/rebuilds", headers=hdr)
            assert list_res.status_code == 200
            assert list_res.json()[0]["defects_processed"] is None

            get_res = client.get(f"/api/v1/analytics/admin/rebuilds/{run_id}", headers=hdr)
            assert get_res.status_code == 200
            assert get_res.json()["id"] == run_id
            assert get_res.json()["defects_processed"] is None
    finally:
        await manager.dispose()
