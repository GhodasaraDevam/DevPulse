import asyncio
import os
from datetime import datetime, timedelta, timezone
from uuid import UUID, uuid4

import pytest
from sqlalchemy import select, text

from core.config import Settings
from core.metrics import AnalyticsMetrics
from db.models import (
    IssueProjection,
    IssueStatusHistory,
    ProcessedEvent,
    RebuildRun,
    StagingIssueProjection,
)
from db.session import DatabaseManager
from events.processor import DomainEventProcessor
from events.schemas import DomainEventEnvelope
from services.rebuild_service import AnalyticsRebuildService, RebuildConflictError
from services.reconciliation_service import AnalyticsReconciliationService

PG_URL = os.environ.get("DEVPULSE_ANALYTICS_E2E_PG_URL", "")

pytestmark = pytest.mark.skipif(
    not PG_URL,
    reason="Isolated PostgreSQL 17 URL (DEVPULSE_ANALYTICS_E2E_PG_URL) not configured",
)


def _pg_settings(batch_size: int = 2) -> Settings:
    return Settings(
        app_env="test",
        database_url=PG_URL,
        database_schema="analytics",
        primary_database_schema="public",
        rabbitmq_consumer_enabled=False,
        jwt_secret="devpulse-test-jwt-secret-key-at-least-32-bytes",
        jwt_issuer="devpulse-backend",
        rebuild_default_batch_size=batch_size,
        reconciliation_default_batch_size=batch_size,
        reconciliation_max_mismatches=50,
        reconciliation_max_scan_rows=5000,
    )


async def _clean_pg(manager: DatabaseManager) -> None:
    async with manager.session_factory() as session:
        async with session.begin():
            await session.execute(
                text(
                    "TRUNCATE TABLE analytics.staging_sprint_issues, analytics.staging_sprints, "
                    "analytics.staging_issues, analytics.staging_projects, analytics.staging_workspaces, "
                    "analytics.reconciliation_runs, analytics.rebuild_runs, analytics.processed_events, "
                    "analytics.sprint_issue_history, analytics.sprint_issues, analytics.sprints, "
                    "analytics.issue_assignee_history, analytics.issue_status_history, analytics.issues, "
                    "analytics.projects, analytics.workspaces CASCADE"
                )
            )
    async with manager.primary_session_factory() as p_session:
        async with p_session.begin():
            await p_session.execute(
                text(
                    "TRUNCATE TABLE public.outbox_events, public.sprint_issues, public.sprints, "
                    "public.issue_activities, public.issues, public.projects, "
                    "public.workspace_members, public.workspaces, public.users CASCADE"
                )
            )


async def _seed_pg_workspace(
    manager: DatabaseManager,
    *,
    ws_id: UUID,
    proj_id: UUID,
    issue_ids: list[UUID],
    ts: datetime,
    status: str = "IN_PROGRESS",
    priority: str = "HIGH",
) -> UUID:
    user_id = uuid4()
    async with manager.primary_session_factory() as p_session:
        async with p_session.begin():
            await p_session.execute(
                text(
                    "INSERT INTO public.users (id, full_name, email, password_hash) "
                    "VALUES (:id, 'PG User', :email, 'hash')"
                ),
                {"id": user_id, "email": f"pg-{uuid4().hex[:8]}@devpulse.local"},
            )
            await p_session.execute(
                text(
                    "INSERT INTO public.workspaces (id, name, slug, created_by, created_at, updated_at) "
                    "VALUES (:id, 'PG WS', :slug, :cb, :ca, :ua)"
                ),
                {"id": ws_id, "slug": f"pg-ws-{uuid4().hex[:8]}", "cb": user_id, "ca": ts, "ua": ts},
            )
            await p_session.execute(
                text(
                    "INSERT INTO public.projects (id, workspace_id, name, project_key, status, created_by, created_at, updated_at) "
                    "VALUES (:id, :ws, 'PG Proj', :pk, 'ACTIVE', :cb, :ca, :ua)"
                ),
                {"id": proj_id, "ws": ws_id, "pk": f"PG{uuid4().hex[:4].upper()}", "cb": user_id, "ca": ts, "ua": ts},
            )
            for idx, iid in enumerate(issue_ids):
                await p_session.execute(
                    text(
                        "INSERT INTO public.issues (id, project_id, issue_key, title, issue_type, status, priority, reporter_id, assignee_id, created_at, updated_at) "
                        "VALUES (:id, :pid, :ik, :t, 'TASK', :st, :pr, :rep, :asg, :ca, :ua)"
                    ),
                    {
                        "id": iid,
                        "pid": proj_id,
                        "ik": f"PG-{idx + 1}",
                        "t": f"PG Issue {idx + 1}",
                        "st": status,
                        "pr": priority,
                        "rep": user_id,
                        "asg": user_id,
                        "ca": ts,
                        "ua": ts,
                    },
                )
    return user_id


@pytest.mark.asyncio
async def test_pg_advisory_lock_contention_between_two_connections_during_cutover() -> None:
    """Scenario 3: Event arriving while cutover holds exclusive pg_advisory_xact_lock blocks
    across two independent DatabaseManager connections and commits cleanly after cutover.
    """
    settings = _pg_settings()
    mgr_rebuild = DatabaseManager(settings)
    mgr_event = DatabaseManager(settings)
    try:
        await _clean_pg(mgr_rebuild)
        ws_id, proj_id, issue_id = uuid4(), uuid4(), uuid4()
        ts = datetime.now(timezone.utc) - timedelta(minutes=5)
        await _seed_pg_workspace(mgr_rebuild, ws_id=ws_id, proj_id=proj_id, issue_ids=[issue_id], ts=ts)

        rebuild_svc = AnalyticsRebuildService(settings, mgr_rebuild)
        # Separate processor with NO shared asyncio.Lock — relies purely on PostgreSQL advisory locks!
        processor = DomainEventProcessor(cutover_lock=None)

        cutover_locked = asyncio.Event()
        release_cutover = asyncio.Event()

        async def hold_during_cutover(_run_id: UUID, _wm: datetime) -> None:
            cutover_locked.set()
            await asyncio.wait_for(release_cutover.wait(), timeout=5.0)

        rebuild_task = asyncio.create_task(
            rebuild_svc.start_rebuild(workspace_id=ws_id, during_cutover_hook=hold_during_cutover)
        )
        await asyncio.wait_for(cutover_locked.wait(), timeout=5.0)

        env = DomainEventEnvelope(
            eventId=uuid4(),
            eventType="ISSUE_STATUS_CHANGED",
            eventVersion=1,
            aggregateType="issue",
            aggregateId=issue_id,
            occurredAt=datetime.now(timezone.utc),
            payload={
                "issueId": str(issue_id),
                "workspaceId": str(ws_id),
                "projectId": str(proj_id),
                "fromStatus": "IN_PROGRESS",
                "toStatus": "DONE",
            },
        )

        async def process_event() -> str:
            async with mgr_event.session_factory() as session:
                res = await processor.process_envelope(env, session)
                return res.status

        event_task = asyncio.create_task(process_event())
        # Give event_task a brief moment to reach pg_advisory_xact_lock_shared; it must still be blocked
        await asyncio.sleep(0.1)
        assert not event_task.done()

        release_cutover.set()
        run = await rebuild_task
        event_status = await event_task
        assert run.status == "COMPLETED"
        assert event_status == "processed"

        async with mgr_rebuild.session_factory() as session:
            issue = await session.get(IssueProjection, issue_id)
            assert issue is not None
            assert issue.status == "DONE"
    finally:
        await mgr_rebuild.dispose()
        await mgr_event.dispose()


@pytest.mark.asyncio
async def test_pg_inflight_primary_tx_before_snapshot_commits_after_and_is_not_deleted() -> None:
    """Critical handoff test: A primary transaction begins BEFORE the rebuild snapshot,
    commits AFTER the snapshot (with occurredAt <= watermark), and its event is processed
    BEFORE cutover. Cutover must preserve it (NOT mark it is_deleted=True).
    """
    settings = _pg_settings()
    mgr_rebuild = DatabaseManager(settings)
    mgr_inflight = DatabaseManager(settings)
    try:
        await _clean_pg(mgr_rebuild)
        ws_id, proj_id, existing_id = uuid4(), uuid4(), uuid4()
        t0 = datetime.now(timezone.utc) - timedelta(minutes=5)
        user_id = await _seed_pg_workspace(
            mgr_rebuild, ws_id=ws_id, proj_id=proj_id, issue_ids=[existing_id], ts=t0
        )

        inflight_issue_id = uuid4()
        inflight_event_id = uuid4()
        pre_snapshot_occurred_at = datetime.now(timezone.utc) - timedelta(seconds=10)

        # Hold an uncommitted primary transaction open before snapshot S starts
        async with mgr_inflight.primary_session_factory() as tx_session:
            await tx_session.begin()
            await tx_session.execute(
                text(
                    "INSERT INTO public.issues (id, project_id, issue_key, title, issue_type, status, priority, reporter_id, created_at, updated_at) "
                    "VALUES (:id, :pid, 'PG-INFLIGHT', 'In-flight issue', 'TASK', 'TODO', 'MEDIUM', :rep, :ca, :ua)"
                ),
                {
                    "id": inflight_issue_id,
                    "pid": proj_id,
                    "rep": user_id,
                    "ca": pre_snapshot_occurred_at,
                    "ua": pre_snapshot_occurred_at,
                },
            )
            await tx_session.execute(
                text(
                    "INSERT INTO public.outbox_events (id, aggregate_type, aggregate_id, event_type, event_version, payload, occurred_at, status, attempts, next_attempt_at) "
                    "VALUES (:id, 'issue', :aid, 'ISSUE_CREATED', 1, '{}'::jsonb, :occ, 'PUBLISHED', 0, :occ)"
                ),
                {"id": inflight_event_id, "aid": inflight_issue_id, "occ": pre_snapshot_occurred_at},
            )

            rebuild_svc = AnalyticsRebuildService(settings, mgr_rebuild)
            processor = DomainEventProcessor()

            async def commit_and_process_before_cutover(_run_id: UUID, _wm: datetime) -> None:
                # Commit the in-flight primary transaction AFTER snapshot S was taken
                await tx_session.commit()
                # Process its event (with occurredAt <= watermark!) BEFORE cutover runs
                env = DomainEventEnvelope(
                    eventId=inflight_event_id,
                    eventType="ISSUE_CREATED",
                    eventVersion=1,
                    aggregateType="issue",
                    aggregateId=inflight_issue_id,
                    occurredAt=pre_snapshot_occurred_at,
                    payload={
                        "issueId": str(inflight_issue_id),
                        "workspaceId": str(ws_id),
                        "projectId": str(proj_id),
                        "issueKey": "PG-INFLIGHT",
                        "title": "In-flight issue",
                        "status": "TODO",
                        "priority": "MEDIUM",
                    },
                )
                async with mgr_inflight.session_factory() as a_session:
                    await processor.process_envelope(env, a_session)

            run = await rebuild_svc.start_rebuild(
                workspace_id=ws_id, before_cutover_hook=commit_and_process_before_cutover
            )
            assert run.status == "COMPLETED"

        async with mgr_rebuild.session_factory() as session:
            preserved = await session.get(IssueProjection, inflight_issue_id)
            assert preserved is not None
            assert preserved.is_deleted is False
            assert preserved.title == "In-flight issue"
    finally:
        await mgr_rebuild.dispose()
        await mgr_inflight.dispose()


@pytest.mark.asyncio
async def test_pg_snapshot_isolates_concurrent_writes_and_handles_delayed_and_post_cutover_events() -> None:
    """Covers Scenarios 1, 2, 4, 5, 7, 8 on real PostgreSQL 17."""
    settings = _pg_settings(batch_size=2)
    mgr_rebuild = DatabaseManager(settings)
    mgr_writer = DatabaseManager(settings)
    try:
        await _clean_pg(mgr_rebuild)
        ws_id, proj_id = uuid4(), uuid4()
        # 5 issues sorted deterministically so keyset pagination runs 3 batches (2, 2, 1)
        issue_ids = sorted([uuid4() for _ in range(5)])
        t_old = datetime.now(timezone.utc) - timedelta(minutes=10)
        t_latest = datetime.now(timezone.utc) - timedelta(minutes=2)
        user_id = await _seed_pg_workspace(
            mgr_rebuild, ws_id=ws_id, proj_id=proj_id, issue_ids=issue_ids, ts=t_latest, status="DONE"
        )

        # Seed a stale analytics projection absent from authoritative public.issues (Scenario 8)
        stale_id = uuid4()
        async with mgr_rebuild.session_factory() as session:
            async with session.begin():
                session.add(
                    IssueProjection(
                        issue_id=stale_id,
                        workspace_id=ws_id,
                        project_id=proj_id,
                        status="TODO",
                        last_event_at=t_old,
                    )
                )

        rebuild_svc = AnalyticsRebuildService(settings, mgr_rebuild)
        processor = DomainEventProcessor()

        concurrent_inserted_id = uuid4()

        async def mutate_primary_after_snapshot(_run_id: UUID, _wm: datetime) -> None:
            # Scenario 7: Concurrent insert, update, delete in public AFTER snapshot S is established
            async with mgr_writer.primary_session_factory() as p_session:
                async with p_session.begin():
                    await p_session.execute(
                        text("DELETE FROM public.issues WHERE id = :id"),
                        {"id": issue_ids[0]},
                    )
                    await p_session.execute(
                        text("UPDATE public.issues SET status = 'CANCELLED' WHERE id = :id"),
                        {"id": issue_ids[1]},
                    )
                    await p_session.execute(
                        text(
                            "INSERT INTO public.issues (id, project_id, issue_key, title, issue_type, status, priority, reporter_id, created_at, updated_at) "
                            "VALUES (:id, :pid, 'PG-NEW', 'Concurrent insert', 'TASK', 'TODO', 'LOW', :rep, :ca, :ua)"
                        ),
                        {"id": concurrent_inserted_id, "pid": proj_id, "rep": user_id, "ca": t_latest, "ua": t_latest},
                    )

        run = await rebuild_svc.start_rebuild(
            workspace_id=ws_id, batch_size=2, after_snapshot_hook=mutate_primary_after_snapshot
        )
        assert run.status == "COMPLETED"
        # Snapshot S saw exact 5 issues (not affected by concurrent delete/insert/update)
        assert run.issues_processed == 5

        async with mgr_rebuild.session_factory() as session:
            stale = await session.get(IssueProjection, stale_id)
            assert stale is not None and stale.is_deleted is True
            rebuilt_1 = await session.get(IssueProjection, issue_ids[1])
            assert rebuilt_1 is not None and rebuilt_1.status == "DONE"

        # Scenario 5: Delayed pre-snapshot event arriving AFTER rebuild must NOT regress DONE -> IN_PROGRESS
        delayed_env = DomainEventEnvelope(
            eventId=uuid4(),
            eventType="ISSUE_STATUS_CHANGED",
            eventVersion=1,
            aggregateType="issue",
            aggregateId=issue_ids[1],
            occurredAt=t_old,
            payload={
                "issueId": str(issue_ids[1]),
                "workspaceId": str(ws_id),
                "projectId": str(proj_id),
                "fromStatus": "TODO",
                "toStatus": "IN_PROGRESS",
            },
        )
        async with mgr_writer.session_factory() as session:
            await processor.process_envelope(delayed_env, session)

        async with mgr_rebuild.session_factory() as session:
            after_delayed = await session.get(IssueProjection, issue_ids[1])
            assert after_delayed is not None and after_delayed.status == "DONE"

        # Scenario 4: Event arriving AFTER cutover updates rebuilt projection cleanly
        post_env = DomainEventEnvelope(
            eventId=uuid4(),
            eventType="ISSUE_STATUS_CHANGED",
            eventVersion=1,
            aggregateType="issue",
            aggregateId=issue_ids[2],
            occurredAt=datetime.now(timezone.utc),
            payload={
                "issueId": str(issue_ids[2]),
                "workspaceId": str(ws_id),
                "projectId": str(proj_id),
                "fromStatus": "DONE",
                "toStatus": "IN_REVIEW",
            },
        )
        async with mgr_writer.session_factory() as session:
            await processor.process_envelope(post_env, session)

        async with mgr_rebuild.session_factory() as session:
            after_post = await session.get(IssueProjection, issue_ids[2])
            assert after_post is not None and after_post.status == "IN_REVIEW"
    finally:
        await mgr_rebuild.dispose()
        await mgr_writer.dispose()


@pytest.mark.asyncio
async def test_pg_two_instances_concurrent_rebuild_and_failure_cleanup_and_retry() -> None:
    """Scenario 6 + failure during cutover + staging cleanup + retry on real PostgreSQL 17."""
    settings = _pg_settings()
    mgr1 = DatabaseManager(settings)
    mgr2 = DatabaseManager(settings)
    try:
        await _clean_pg(mgr1)
        ws_id, proj_id, issue_id = uuid4(), uuid4(), uuid4()
        ts = datetime.now(timezone.utc) - timedelta(minutes=5)
        await _seed_pg_workspace(mgr1, ws_id=ws_id, proj_id=proj_id, issue_ids=[issue_id], ts=ts)

        svc1 = AnalyticsRebuildService(settings, mgr1)
        svc2 = AnalyticsRebuildService(settings, mgr2)

        entered = asyncio.Event()
        release = asyncio.Event()

        async def pause(_run_id: UUID, _wm: datetime) -> None:
            entered.set()
            await asyncio.wait_for(release.wait(), timeout=5.0)

        t1 = asyncio.create_task(svc1.start_rebuild(workspace_id=ws_id, after_snapshot_hook=pause))
        await asyncio.wait_for(entered.wait(), timeout=5.0)

        with pytest.raises(RebuildConflictError):
            await svc2.start_rebuild(workspace_id=ws_id)

        release.set()
        run1 = await t1
        assert run1.status == "COMPLETED"

        # Failure during cutover rolls back atomically, cleans staging, and retry succeeds
        def boom(_run_id: UUID, _wm: datetime) -> None:
            raise RuntimeError("Simulated cutover failure")

        with pytest.raises(RuntimeError, match="Simulated cutover failure"):
            await svc1.start_rebuild(workspace_id=ws_id, during_cutover_hook=boom)

        async with mgr1.session_factory() as session:
            assert len(list(await session.scalars(select(StagingIssueProjection)))) == 0
            failed_run = (await svc1.list_runs(limit=1))[0]
            assert failed_run.status == "FAILED"

        retried = await svc1.retry_rebuild(failed_run.id)
        assert retried.status == "COMPLETED"
    finally:
        await mgr1.dispose()
        await mgr2.dispose()


@pytest.mark.asyncio
async def test_pg_reconciliation_multibatch_max_scan_and_grouped_aggregates() -> None:
    """Reconciliation across multiple batches, max_scan_rows boundary, and grouped status/priority aggregates."""
    settings = _pg_settings(batch_size=2)
    mgr = DatabaseManager(settings)
    try:
        await _clean_pg(mgr)
        ws_id, proj_id = uuid4(), uuid4()
        issue_ids = sorted([uuid4() for _ in range(5)])
        ts = datetime.now(timezone.utc) - timedelta(minutes=5)
        await _seed_pg_workspace(
            mgr, ws_id=ws_id, proj_id=proj_id, issue_ids=issue_ids, ts=ts, status="IN_PROGRESS", priority="HIGH"
        )

        rebuild_svc = AnalyticsRebuildService(settings, mgr)
        await rebuild_svc.start_rebuild(workspace_id=ws_id, batch_size=2)

        rec_svc = AnalyticsReconciliationService(settings, mgr)
        clean = await rec_svc.reconcile(workspace_id=ws_id, batch_size=2)
        assert clean.scan_status == "COMPLETED"
        assert clean.complete is True
        assert clean.total_discrepancies == 0

        # Mutate one issue projection to trigger field_mismatch + grouped status/priority aggregate_mismatch
        async with mgr.session_factory() as session:
            async with session.begin():
                row = await session.get(IssueProjection, issue_ids[0])
                assert row is not None
                row.status = "DONE"
                row.priority = "LOW"

        drift = await rec_svc.reconcile(workspace_id=ws_id, batch_size=2)
        assert drift.scan_status == "COMPLETED"
        kinds = {d["kind"] for d in drift.discrepancies}
        assert "field_mismatch" in kinds
        assert "aggregate_mismatch" in kinds

        # max_scan_rows=3 stops scan early and reports INCOMPLETE_BOUNDED
        bounded = await rec_svc.reconcile(workspace_id=ws_id, batch_size=2, max_scan_rows=3)
        assert bounded.scan_status == "INCOMPLETE_BOUNDED"
        assert bounded.complete is False
    finally:
        await mgr.dispose()
