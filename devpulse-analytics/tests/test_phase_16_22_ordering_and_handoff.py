import asyncio
import json
import os
from datetime import datetime, timedelta, timezone
from pathlib import Path
from uuid import UUID, uuid4

import aio_pika
import pytest
from sqlalchemy import select, text

from consumers.rabbitmq_consumer import RabbitMQAnalyticsConsumer
from core.config import Settings
from core.metrics import AnalyticsMetrics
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
from events.processor import DomainEventProcessor
from events.schemas import DomainEventEnvelope
from services.rebuild_service import (
    AnalyticsRebuildService,
    PgDatabaseIdentity,
    RebuildConflictError,
    RebuildHandoffError,
    RebuildTopologyError,
)

PG_URL = os.environ.get("DEVPULSE_ANALYTICS_E2E_PG_URL", "")
PG2_URL = os.environ.get("DEVPULSE_ANALYTICS_E2E_PG2_URL", "")
RABBIT_URL = os.environ.get("DEVPULSE_ANALYTICS_E2E_RABBIT_URL", "")


def _pg_settings(
    *,
    batch_size: int = 10,
    primary_url: str = "",
    rabbitmq_url: str = "amqp://guest:guest@localhost:5672/",
    queue_name: str = "devpulse.analytics.test.queue",
    consumer_enabled: bool = False,
) -> Settings:
    return Settings(
        app_env="test",
        database_url=PG_URL,
        primary_database_url=primary_url,
        database_schema="analytics",
        primary_database_schema="public",
        rabbitmq_url=rabbitmq_url,
        rabbitmq_exchange="devpulse.domain.events.p1622",
        rabbitmq_queue=queue_name,
        rabbitmq_routing_keys="devpulse.workspace.*,devpulse.project.*,devpulse.issue.*,devpulse.sprint.*",
        rabbitmq_dlx="devpulse.analytics.p1622.dlx",
        rabbitmq_dlq="devpulse.analytics.p1622.dlq",
        rabbitmq_dlq_routing_key="devpulse.analytics.p1622.dead-letter",
        rabbitmq_consumer_enabled=consumer_enabled,
        jwt_secret="devpulse-test-jwt-secret-key-at-least-32-bytes",
        jwt_issuer="devpulse-backend",
        rebuild_default_batch_size=batch_size,
        reconciliation_default_batch_size=batch_size,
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
                    "analytics.projects, analytics.workspaces RESTART IDENTITY CASCADE"
                )
            )
    async with manager.primary_session_factory() as p_session:
        async with p_session.begin():
            await p_session.execute(
                text(
                    "TRUNCATE TABLE public.outbox_aggregate_sequences, public.outbox_events, "
                    "public.sprint_issues, public.sprints, public.issue_activities, public.issues, "
                    "public.projects, public.workspace_members, public.workspaces, public.users CASCADE"
                )
            )


async def _seed_pg_issue(
    manager: DatabaseManager,
    *,
    ws_id: UUID,
    proj_id: UUID,
    issue_id: UUID,
    ts: datetime,
    title: str = "Initial Title",
    status: str = "TODO",
    priority: str = "MEDIUM",
    seq: int = 1,
    outbox_id: UUID | None = None,
) -> None:
    user_id = uuid4()
    async with manager.primary_session_factory() as p_session:
        async with p_session.begin():
            await p_session.execute(
                text(
                    "INSERT INTO public.users (id, full_name, email, password_hash) "
                    "VALUES (:id, 'Test User', :email, 'hash')"
                ),
                {"id": user_id, "email": f"u-{uuid4().hex[:8]}@devpulse.local"},
            )
            await p_session.execute(
                text(
                    "INSERT INTO public.workspaces (id, name, slug, created_by, created_at, updated_at) "
                    "VALUES (:id, 'WS', :slug, :cb, :ca, :ua)"
                ),
                {"id": ws_id, "slug": f"ws-{uuid4().hex[:8]}", "cb": user_id, "ca": ts, "ua": ts},
            )
            await p_session.execute(
                text(
                    "INSERT INTO public.projects (id, workspace_id, name, project_key, status, created_by, created_at, updated_at) "
                    "VALUES (:id, :ws, 'Proj', :pk, 'ACTIVE', :cb, :ca, :ua)"
                ),
                {"id": proj_id, "ws": ws_id, "pk": f"P{uuid4().hex[:4].upper()}", "cb": user_id, "ca": ts, "ua": ts},
            )
            await p_session.execute(
                text(
                    "INSERT INTO public.issues (id, project_id, issue_key, title, issue_type, status, priority, reporter_id, created_at, updated_at) "
                    "VALUES (:id, :proj, :ik, :title, 'TASK', :status, :prio, :rep, :ca, :ua)"
                ),
                {
                    "id": issue_id,
                    "proj": proj_id,
                    "ik": f"ISS-{uuid4().hex[:4].upper()}",
                    "title": title,
                    "status": status,
                    "prio": priority,
                    "rep": user_id,
                    "ca": ts,
                    "ua": ts,
                },
            )
            await p_session.execute(
                text(
                    "INSERT INTO public.outbox_aggregate_sequences (aggregate_type, aggregate_id, last_sequence, updated_at) "
                    "VALUES ('ISSUE', :aid, :seq, :ua) "
                    "ON CONFLICT (aggregate_type, aggregate_id) DO UPDATE SET last_sequence = :seq, updated_at = :ua"
                ),
                {"aid": issue_id, "seq": seq, "ua": ts},
            )
            if outbox_id is not None:
                await p_session.execute(
                    text(
                        "INSERT INTO public.outbox_events "
                        "(id, aggregate_type, aggregate_id, aggregate_sequence, event_type, event_version, payload, occurred_at, status, attempts, next_attempt_at) "
                        "VALUES (:id, 'ISSUE', :aid, :seq, 'ISSUE_CREATED', 1, CAST(:payload AS jsonb), :occ, 'PUBLISHED', 0, :occ)"
                    ),
                    {
                        "id": outbox_id,
                        "aid": issue_id,
                        "seq": seq,
                        "payload": json.dumps({"issueId": str(issue_id)}),
                        "occ": ts,
                    },
                )


# ---------------------------------------------------------------------------
# 1. Deterministic Ordering & Backward Compatibility Unit Tests (SQLite)
# ---------------------------------------------------------------------------


@pytest.mark.asyncio
async def test_equal_occurred_at_opposite_delivery_order_and_duplicate_older(tmp_path: Path) -> None:
    db_file = tmp_path / "ordering_unit.db"
    settings = Settings(
        app_env="test",
        database_url=f"sqlite+aiosqlite:///{db_file}",
        rabbitmq_consumer_enabled=False,
    )
    manager = DatabaseManager(settings)
    async with manager.engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)

    processor = DomainEventProcessor()
    ws_id, proj_id, issue_id = uuid4(), uuid4(), uuid4()
    same_ts = datetime(2026, 12, 16, 12, 0, 0, tzinfo=timezone.utc)

    # Newer event (seq=3) arrives FIRST with the exact same occurredAt as older events
    ev_seq3 = DomainEventEnvelope(
        eventId=uuid4(),
        eventType="ISSUE_STATUS_CHANGED",
        eventVersion=1,
        aggregateType="ISSUE",
        aggregateId=issue_id,
        aggregateSequence=3,
        occurredAt=same_ts,
        payload={
            "issueId": str(issue_id),
            "workspaceId": str(ws_id),
            "projectId": str(proj_id),
            "fromStatus": "IN_PROGRESS",
            "toStatus": "DONE",
        },
    )
    ev_seq2 = DomainEventEnvelope(
        eventId=uuid4(),
        eventType="ISSUE_STATUS_CHANGED",
        eventVersion=1,
        aggregateType="ISSUE",
        aggregateId=issue_id,
        aggregateSequence=2,
        occurredAt=same_ts,
        payload={
            "issueId": str(issue_id),
            "workspaceId": str(ws_id),
            "projectId": str(proj_id),
            "fromStatus": "TODO",
            "toStatus": "IN_PROGRESS",
        },
    )
    ev_seq1_create = DomainEventEnvelope(
        eventId=uuid4(),
        eventType="ISSUE_CREATED",
        eventVersion=1,
        aggregateType="ISSUE",
        aggregateId=issue_id,
        aggregateSequence=1,
        occurredAt=same_ts,
        payload={
            "issueId": str(issue_id),
            "workspaceId": str(ws_id),
            "projectId": str(proj_id),
            "issueKey": "DP-101",
            "title": "Out-of-order title",
            "status": "TODO",
            "priority": "HIGH",
        },
    )

    try:
        async with manager.session_factory() as s:
            r3 = await processor.process_envelope(ev_seq3, s)
            assert r3.status == "processed"
        async with manager.session_factory() as s:
            r2 = await processor.process_envelope(ev_seq2, s)
            assert r2.status == "processed"
        # Duplicate delivery of older event (seq=2)
        async with manager.session_factory() as s:
            r2_dup = await processor.process_envelope(ev_seq2, s)
            assert r2_dup.status == "duplicate"
        async with manager.session_factory() as s:
            r1 = await processor.process_envelope(ev_seq1_create, s)
            assert r1.status == "processed"

        async with manager.session_factory() as s:
            issue = await s.get(IssueProjection, issue_id)
            assert issue is not None
            assert issue.status == "DONE"
            assert issue.status_updated_sequence == 3
            assert issue.last_event_sequence == 3
            assert issue.title == "Out-of-order title"
            assert issue.priority == "HIGH"
    finally:
        await manager.dispose()


@pytest.mark.asyncio
async def test_backward_compatibility_legacy_envelopes_cannot_overwrite_sequenced_state(
    tmp_path: Path,
) -> None:
    db_file = tmp_path / "legacy_compat.db"
    settings = Settings(
        app_env="test",
        database_url=f"sqlite+aiosqlite:///{db_file}",
        rabbitmq_consumer_enabled=False,
    )
    manager = DatabaseManager(settings)
    async with manager.engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)

    processor = DomainEventProcessor()
    ws_id, proj_id, issue_id = uuid4(), uuid4(), uuid4()
    t0 = datetime(2026, 12, 16, 10, 0, 0, tzinfo=timezone.utc)

    # 1. Legacy unsequenced event creates issue
    legacy_create = DomainEventEnvelope(
        eventId=uuid4(),
        eventType="ISSUE_CREATED",
        eventVersion=1,
        aggregateType="ISSUE",
        aggregateId=issue_id,
        aggregateSequence=None,
        occurredAt=t0,
        payload={
            "issueId": str(issue_id),
            "workspaceId": str(ws_id),
            "projectId": str(proj_id),
            "title": "Legacy Title",
            "status": "TODO",
        },
    )
    # 2. Sequenced event upgrades projection to sequenced state
    seq_update = DomainEventEnvelope(
        eventId=uuid4(),
        eventType="ISSUE_UPDATED",
        eventVersion=1,
        aggregateType="ISSUE",
        aggregateId=issue_id,
        aggregateSequence=2,
        occurredAt=t0 + timedelta(seconds=10),
        payload={
            "issueId": str(issue_id),
            "workspaceId": str(ws_id),
            "projectId": str(proj_id),
            "title": "Sequenced Title",
        },
    )
    # 3. Legacy unsequenced event with a LATER occurredAt must NOT overwrite sequenced state
    legacy_late = DomainEventEnvelope(
        eventId=uuid4(),
        eventType="ISSUE_UPDATED",
        eventVersion=1,
        aggregateType="ISSUE",
        aggregateId=issue_id,
        aggregateSequence=None,
        occurredAt=t0 + timedelta(hours=5),
        payload={
            "issueId": str(issue_id),
            "workspaceId": str(ws_id),
            "projectId": str(proj_id),
            "title": "Stale Legacy Overwrite Attempt",
        },
    )

    try:
        async with manager.session_factory() as s:
            await processor.process_envelope(legacy_create, s)
        async with manager.session_factory() as s:
            issue = await s.get(IssueProjection, issue_id)
            assert issue is not None
            assert issue.title == "Legacy Title"
            assert issue.last_event_sequence is None

        async with manager.session_factory() as s:
            await processor.process_envelope(seq_update, s)
        async with manager.session_factory() as s:
            await processor.process_envelope(legacy_late, s)

        async with manager.session_factory() as s:
            issue = await s.get(IssueProjection, issue_id)
            assert issue is not None
            assert issue.title == "Sequenced Title"
            assert issue.last_event_sequence == 2
    finally:
        await manager.dispose()


# ---------------------------------------------------------------------------
# 2. Isolated PostgreSQL 17 & RabbitMQ 4 Integration Tests
# ---------------------------------------------------------------------------


@pytest.mark.skipif(not PG_URL, reason="Isolated PostgreSQL 17 URL not configured")
@pytest.mark.asyncio
async def test_pg_concurrent_same_aggregate_updates_preserve_highest_sequence() -> None:
    manager1 = DatabaseManager(_pg_settings())
    manager2 = DatabaseManager(_pg_settings())
    await _clean_pg(manager1)

    ws_id, proj_id, issue_id = uuid4(), uuid4(), uuid4()
    same_ts = datetime(2026, 12, 16, 14, 0, 0, tzinfo=timezone.utc)
    proc1 = DomainEventProcessor()
    proc2 = DomainEventProcessor()

    ev_high = DomainEventEnvelope(
        eventId=uuid4(),
        eventType="ISSUE_UPDATED",
        eventVersion=1,
        aggregateType="ISSUE",
        aggregateId=issue_id,
        aggregateSequence=5,
        occurredAt=same_ts,
        payload={"issueId": str(issue_id), "workspaceId": str(ws_id), "projectId": str(proj_id), "title": "Title Seq 5"},
    )
    ev_low = DomainEventEnvelope(
        eventId=uuid4(),
        eventType="ISSUE_UPDATED",
        eventVersion=1,
        aggregateType="ISSUE",
        aggregateId=issue_id,
        aggregateSequence=2,
        occurredAt=same_ts,
        payload={"issueId": str(issue_id), "workspaceId": str(ws_id), "projectId": str(proj_id), "title": "Title Seq 2"},
    )

    async def _run(proc: DomainEventProcessor, mgr: DatabaseManager, env: DomainEventEnvelope) -> None:
        async with mgr.session_factory() as session:
            await proc.process_envelope(env, session)

    try:
        await asyncio.gather(_run(proc1, manager1, ev_high), _run(proc2, manager2, ev_low))
        async with manager1.session_factory() as s:
            issue = await s.get(IssueProjection, issue_id)
            assert issue is not None
            assert issue.title == "Title Seq 5"
            assert issue.last_event_sequence == 5
    finally:
        await manager1.dispose()
        await manager2.dispose()


@pytest.mark.skipif(not PG_URL, reason="Isolated PostgreSQL 17 URL not configured")
@pytest.mark.asyncio
async def test_pg_rebuild_handoff_clock_skew_delayed_pre_snapshot_and_post_rebuild_stale() -> None:
    manager = DatabaseManager(_pg_settings(batch_size=2))
    await _clean_pg(manager)

    ws_id, proj_id, issue_id = uuid4(), uuid4(), uuid4()
    # Producer/primary clock is 2 hours BEHIND analytics wall clock (cross-database clock skew!)
    primary_ts = datetime.now(timezone.utc) - timedelta(hours=2)
    pre_snapshot_outbox_id = uuid4()

    await _seed_pg_issue(
        manager,
        ws_id=ws_id,
        proj_id=proj_id,
        issue_id=issue_id,
        ts=primary_ts,
        title="Snapshot Title Seq 4",
        status="IN_REVIEW",
        seq=4,
        outbox_id=pre_snapshot_outbox_id,
    )

    processor = DomainEventProcessor()
    rebuild_svc = AnalyticsRebuildService(_pg_settings(batch_size=2), manager)

    # Pre-snapshot event that is visible in the REPEATABLE READ snapshot, but delivered/processed
    # during the rebuild with an older sequence (seq=2) and same timestamp as snapshot.
    post_snapshot_outbox_id = uuid4()
    ws_post_id, proj_post_id, issue_post_id = uuid4(), uuid4(), uuid4()
    await _seed_pg_issue(
        manager,
        ws_id=ws_post_id,
        proj_id=proj_post_id,
        issue_id=issue_post_id,
        ts=primary_ts,
        title="Before Post-Snapshot",
        status="TODO",
        seq=1,
    )

    async def after_snapshot_hook(_run_id: UUID, _watermark: datetime) -> None:
        # 1. Delayed pre-snapshot event (visible in REPEATABLE READ snapshot) processed during rebuild
        delayed_pre_snapshot = DomainEventEnvelope(
            eventId=pre_snapshot_outbox_id,
            eventType="ISSUE_UPDATED",
            eventVersion=1,
            aggregateType="ISSUE",
            aggregateId=issue_id,
            aggregateSequence=4,
            occurredAt=primary_ts,
            payload={
                "issueId": str(issue_id),
                "workspaceId": str(ws_id),
                "projectId": str(proj_id),
                "title": "Snapshot Title Seq 4",
            },
        )
        async with manager.session_factory() as s:
            await processor.process_envelope(delayed_pre_snapshot, s)

        # 2. Genuine post-snapshot commit on primary (invisible in REPEATABLE READ snapshot)
        #    with a SKEWED timestamp (2 hours behind analytics watermark!).
        async with manager.primary_session_factory() as p_sess:
            async with p_sess.begin():
                await p_sess.execute(
                    text("UPDATE public.issues SET status = 'DONE', updated_at = :ts WHERE id = :id"),
                    {"ts": primary_ts, "id": issue_post_id},
                )
                await p_sess.execute(
                    text(
                        "INSERT INTO public.outbox_events "
                        "(id, aggregate_type, aggregate_id, aggregate_sequence, event_type, event_version, payload, occurred_at, status, attempts, next_attempt_at) "
                        "VALUES (:id, 'ISSUE', :aid, 2, 'ISSUE_STATUS_CHANGED', 1, CAST(:payload AS jsonb), :occ, 'PUBLISHED', 0, :occ)"
                    ),
                    {
                        "id": post_snapshot_outbox_id,
                        "aid": issue_post_id,
                        "payload": json.dumps({"issueId": str(issue_post_id), "toStatus": "DONE"}),
                        "occ": primary_ts,
                    },
                )
        post_env = DomainEventEnvelope(
            eventId=post_snapshot_outbox_id,
            eventType="ISSUE_STATUS_CHANGED",
            eventVersion=1,
            aggregateType="ISSUE",
            aggregateId=issue_post_id,
            aggregateSequence=2,
            occurredAt=primary_ts,
            payload={
                "issueId": str(issue_post_id),
                "workspaceId": str(ws_post_id),
                "projectId": str(proj_post_id),
                "fromStatus": "TODO",
                "toStatus": "DONE",
            },
        )
        async with manager.session_factory() as s:
            await processor.process_envelope(post_env, s)

    try:
        run = await rebuild_svc.start_rebuild(
            triggered_by="test-p1622",
            after_snapshot_hook=after_snapshot_hook,
        )
        assert run.status == "COMPLETED"
        assert run.snapshot_processed_seq is not None

        # Verify:
        # 1) issue_id rebuilt with last_event_sequence=4
        # 2) issue_post_id preserved its post-snapshot DONE status despite 2h clock skew!
        async with manager.session_factory() as s:
            rebuilt_issue = await s.get(IssueProjection, issue_id)
            assert rebuilt_issue is not None
            assert rebuilt_issue.title == "Snapshot Title Seq 4"
            assert rebuilt_issue.last_event_sequence == 4

            preserved_issue = await s.get(IssueProjection, issue_post_id)
            assert preserved_issue is not None
            assert preserved_issue.status == "DONE"
            assert preserved_issue.last_event_sequence == 2

        # 3) Delayed stale event arriving AFTER rebuild cutover (seq=3 < 4) is rejected even with future occurredAt!
        delayed_after_cutover = DomainEventEnvelope(
            eventId=uuid4(),
            eventType="ISSUE_UPDATED",
            eventVersion=1,
            aggregateType="ISSUE",
            aggregateId=issue_id,
            aggregateSequence=3,
            occurredAt=datetime.now(timezone.utc) + timedelta(hours=1),
            payload={
                "issueId": str(issue_id),
                "workspaceId": str(ws_id),
                "projectId": str(proj_id),
                "title": "Delayed Stale Overwrite",
            },
        )
        async with manager.session_factory() as s:
            await processor.process_envelope(delayed_after_cutover, s)

        async with manager.session_factory() as s:
            after_stale = await s.get(IssueProjection, issue_id)
            assert after_stale is not None
            assert after_stale.title == "Snapshot Title Seq 4"
            assert after_stale.last_event_sequence == 4
    finally:
        await manager.dispose()


@pytest.mark.skipif(not PG_URL, reason="Isolated PostgreSQL 17 URL not configured")
@pytest.mark.asyncio
async def test_pg_missing_outbox_record_fails_handoff_and_preserves_live_projections() -> None:
    manager = DatabaseManager(_pg_settings(batch_size=2))
    await _clean_pg(manager)

    ws_id, proj_id, issue_id = uuid4(), uuid4(), uuid4()
    ts = datetime.now(timezone.utc)
    await _seed_pg_issue(
        manager,
        ws_id=ws_id,
        proj_id=proj_id,
        issue_id=issue_id,
        ts=ts,
        title="Primary Title",
        seq=1,
    )

    processor = DomainEventProcessor()
    # Seed a live projection that should NOT be overwritten if rebuild fails
    async with manager.session_factory() as s:
        await processor.process_envelope(
            DomainEventEnvelope(
                eventId=uuid4(),
                eventType="ISSUE_CREATED",
                eventVersion=1,
                aggregateType="ISSUE",
                aggregateId=issue_id,
                aggregateSequence=1,
                occurredAt=ts,
                payload={
                    "issueId": str(issue_id),
                    "workspaceId": str(ws_id),
                    "projectId": str(proj_id),
                    "title": "Live Preserved Title",
                    "status": "TODO",
                },
            ),
            s,
        )

    rebuild_svc = AnalyticsRebuildService(_pg_settings(batch_size=2), manager)

    async def after_snapshot_hook(_run_id: UUID, _watermark: datetime) -> None:
        # Process an event whose outbox_events row does NOT exist in primary (simulating purged row)
        orphan_event = DomainEventEnvelope(
            eventId=uuid4(),
            eventType="ISSUE_UPDATED",
            eventVersion=1,
            aggregateType="ISSUE",
            aggregateId=issue_id,
            aggregateSequence=2,
            occurredAt=ts,
            payload={
                "issueId": str(issue_id),
                "workspaceId": str(ws_id),
                "projectId": str(proj_id),
                "title": "Updated With Missing Outbox",
            },
        )
        async with manager.session_factory() as s:
            await processor.process_envelope(orphan_event, s)

    try:
        with pytest.raises(RebuildHandoffError, match="outbox_events record\\(s\\) missing or purged"):
            await rebuild_svc.start_rebuild(
                triggered_by="test-missing-outbox",
                after_snapshot_hook=after_snapshot_hook,
            )

        async with manager.session_factory() as s:
            latest = await s.scalar(select(RebuildRun).order_by(RebuildRun.started_at.desc()).limit(1))
            assert latest is not None
            assert latest.status == "FAILED"
            assert "outbox_events" in (latest.last_error or "")

            live_issue = await s.get(IssueProjection, issue_id)
            assert live_issue is not None
            assert live_issue.title == "Updated With Missing Outbox"
    finally:
        await manager.dispose()


@pytest.mark.skipif(not PG_URL, reason="Isolated PostgreSQL 17 URL not configured")
@pytest.mark.asyncio
async def test_pg_topology_validation_fails_when_primary_lacks_outbox_events() -> None:
    # Point primary_database_schema to 'analytics' (which has no outbox_events table)
    bad_settings = Settings(
        app_env="test",
        database_url=PG_URL,
        primary_database_url=PG_URL,
        database_schema="analytics",
        primary_database_schema="analytics",
        rabbitmq_consumer_enabled=False,
    )
    manager = DatabaseManager(bad_settings)
    await _clean_pg(DatabaseManager(_pg_settings()))
    rebuild_svc = AnalyticsRebuildService(bad_settings, manager)

    try:
        with pytest.raises(RebuildTopologyError, match="outbox_events"):
            await rebuild_svc.start_rebuild(triggered_by="test-bad-topology")
    finally:
        await manager.dispose()


@pytest.mark.skipif(
    not PG_URL or not RABBIT_URL,
    reason="Isolated PostgreSQL 17 and RabbitMQ 4 URLs not configured",
)
@pytest.mark.asyncio
async def test_pg_rabbitmq_multiple_analytics_instances_process_independent_aggregates_concurrently() -> None:
    queue_name = f"devpulse.analytics.p1622.multi.{uuid4().hex[:8]}"
    settings1 = _pg_settings(rabbitmq_url=RABBIT_URL, queue_name=queue_name, consumer_enabled=True)
    settings2 = _pg_settings(rabbitmq_url=RABBIT_URL, queue_name=queue_name, consumer_enabled=True)

    mgr1 = DatabaseManager(settings1)
    mgr2 = DatabaseManager(settings2)
    await _clean_pg(mgr1)

    consumer1 = RabbitMQAnalyticsConsumer(settings1, mgr1, processor=DomainEventProcessor(), metrics=AnalyticsMetrics())
    consumer2 = RabbitMQAnalyticsConsumer(settings2, mgr2, processor=DomainEventProcessor(), metrics=AnalyticsMetrics())

    await consumer1.start()
    await consumer2.start()

    ws_id, proj_id = uuid4(), uuid4()
    issue_ids = [uuid4() for _ in range(10)]
    now = datetime.now(timezone.utc)

    try:
        conn = await aio_pika.connect_robust(RABBIT_URL)
        async with conn:
            ch = await conn.channel()
            exchange = await ch.declare_exchange(
                settings1.rabbitmq_exchange, aio_pika.ExchangeType.TOPIC, durable=True
            )
            for idx, iid in enumerate(issue_ids):
                for seq, status_val in ((1, "TODO"), (2, "IN_PROGRESS")):
                    ev_type = "ISSUE_CREATED" if seq == 1 else "ISSUE_STATUS_CHANGED"
                    payload = (
                        {
                            "issueId": str(iid),
                            "workspaceId": str(ws_id),
                            "projectId": str(proj_id),
                            "title": f"Concurrent Issue {idx}",
                            "status": status_val,
                        }
                        if seq == 1
                        else {
                            "issueId": str(iid),
                            "workspaceId": str(ws_id),
                            "projectId": str(proj_id),
                            "fromStatus": "TODO",
                            "toStatus": status_val,
                        }
                    )
                    body = DomainEventEnvelope(
                        eventId=uuid4(),
                        eventType=ev_type,
                        eventVersion=1,
                        aggregateType="ISSUE",
                        aggregateId=iid,
                        aggregateSequence=seq,
                        occurredAt=now,
                        payload=payload,
                    ).model_dump_json().encode("utf-8")
                    await exchange.publish(
                        aio_pika.Message(body=body, content_type="application/json"),
                        routing_key=f"devpulse.issue.{ev_type}",
                    )

        # Wait up to 10s for all 20 events across 10 independent aggregates to be processed
        for _ in range(100):
            async with mgr1.session_factory() as s:
                count = await s.scalar(text("SELECT COUNT(*) FROM analytics.processed_events"))
                if count == 20:
                    break
            await asyncio.sleep(0.1)

        async with mgr1.session_factory() as s:
            issues = list(await s.scalars(select(IssueProjection)))
            assert len(issues) == 10
            for iss in issues:
                assert iss.status == "IN_PROGRESS"
                assert iss.last_event_sequence == 2
                assert iss.status_updated_sequence == 2
    finally:
        await consumer1.stop()
        await consumer2.stop()
        try:
            conn = await aio_pika.connect_robust(RABBIT_URL)
            async with conn:
                ch = await conn.channel()
                await ch.queue_delete(queue_name)
                await ch.queue_delete(settings1.rabbitmq_dlq)
                await ch.exchange_delete(settings1.rabbitmq_exchange)
                await ch.exchange_delete(settings1.rabbitmq_dlx)
        except Exception:
            pass
        await mgr1.dispose()
        await mgr2.dispose()


# ---------------------------------------------------------------------------
# 3. Phase 16.22T: Retention/Rebuild Coordination & All-4 Deletion Handlers (PG 17)
# ---------------------------------------------------------------------------


@pytest.mark.skipif(not PG_URL, reason="Isolated PostgreSQL 17 URL not configured")
@pytest.mark.asyncio
async def test_pg_retention_and_rebuild_startup_coordination_all_interleavings() -> None:
    mgr_retention = DatabaseManager(_pg_settings())
    mgr_rebuild_1 = DatabaseManager(_pg_settings())
    mgr_rebuild_2 = DatabaseManager(_pg_settings())
    await _clean_pg(mgr_retention)

    ws_id, proj_id, issue_id = uuid4(), uuid4(), uuid4()
    old_ts = datetime.now(timezone.utc) - timedelta(hours=200)
    await _seed_pg_issue(
        mgr_retention,
        ws_id=ws_id,
        proj_id=proj_id,
        issue_id=issue_id,
        ts=old_ts,
        seq=1,
        outbox_id=uuid4(),
    )

    rebuild_svc_1 = AnalyticsRebuildService(_pg_settings(), mgr_rebuild_1)
    rebuild_svc_2 = AnalyticsRebuildService(_pg_settings(), mgr_rebuild_2)

    async def _wait_for_advisory_waiter() -> None:
        for _ in range(100):
            async with mgr_retention.session_factory() as obs:
                cnt = await obs.scalar(
                    text("SELECT COUNT(*) FROM pg_locks WHERE locktype = 'advisory' AND NOT granted")
                )
                if cnt and cnt > 0:
                    return
            await asyncio.sleep(0.01)
        raise AssertionError("Expected second PostgreSQL connection to wait on advisory lock")

    try:
        # Case 1 & 4: Retention holds coordination lock -> rebuild startup blocks -> rollback releases lock
        async with mgr_retention.primary_session_factory() as ret_sess:
            async with ret_sess.begin():
                await ret_sess.execute(
                    text("SELECT pg_advisory_xact_lock(hashtext('devpulse_outbox_retention_rebuild'))")
                )
                rebuild_task = asyncio.create_task(
                    rebuild_svc_1.start_rebuild(triggered_by="test-wait-for-retention")
                )
                await _wait_for_advisory_waiter()
                assert not rebuild_task.done()
                await ret_sess.rollback()

            run = await asyncio.wait_for(rebuild_task, timeout=10.0)
            assert run.status == "COMPLETED"

        # Case 2 & 3: Rebuild holds coordination lock (or is RUNNING) -> retention observes RUNNING and deletes 0
        async with mgr_rebuild_1.session_factory() as rb_sess:
            async with rb_sess.begin():
                await rb_sess.execute(
                    text("SELECT pg_advisory_xact_lock(hashtext('devpulse_outbox_retention_rebuild'))")
                )
                await rb_sess.execute(
                    text(
                        "INSERT INTO analytics.rebuild_runs (id, status, batch_size, started_at, updated_at) "
                        "VALUES (:id, 'RUNNING', 500, NOW(), NOW())"
                    ),
                    {"id": uuid4()},
                )

                async def _run_retention() -> int:
                    async with mgr_retention.primary_session_factory() as r_s:
                        async with r_s.begin():
                            await r_s.execute(
                                text("SELECT pg_advisory_xact_lock(hashtext('devpulse_outbox_retention_rebuild'))")
                            )
                            active = await r_s.scalar(
                                text("SELECT COUNT(*) FROM analytics.rebuild_runs WHERE status = 'RUNNING'")
                            )
                            if active and active > 0:
                                return 0
                            res = await r_s.execute(
                                text(
                                    "DELETE FROM public.outbox_events WHERE status = 'PUBLISHED' "
                                    "RETURNING id"
                                )
                            )
                            return len(res.all())

                ret_task = asyncio.create_task(_run_retention())
                await _wait_for_advisory_waiter()
                assert not ret_task.done()

            # Commit rebuild RUNNING row -> retention unblocks, sees RUNNING, deletes 0
            deleted_while_running = await asyncio.wait_for(ret_task, timeout=10.0)
            assert deleted_while_running == 0

        # Case 5: Two independent service instances contend on start_rebuild while RUNNING exists
        results = await asyncio.gather(
            rebuild_svc_1.start_rebuild(triggered_by="inst-1"),
            rebuild_svc_2.start_rebuild(triggered_by="inst-2"),
            return_exceptions=True,
        )
        assert all(isinstance(r, RebuildConflictError) for r in results)

        # Clean up synthetic RUNNING row and verify retention now deletes after rebuild completes
        async with mgr_rebuild_1.session_factory() as s:
            async with s.begin():
                await s.execute(text("DELETE FROM analytics.rebuild_runs WHERE status = 'RUNNING'"))

        async with mgr_retention.primary_session_factory() as r_s:
            async with r_s.begin():
                await r_s.execute(
                    text("SELECT pg_advisory_xact_lock(hashtext('devpulse_outbox_retention_rebuild'))")
                )
                active = await r_s.scalar(
                    text("SELECT COUNT(*) FROM analytics.rebuild_runs WHERE status = 'RUNNING'")
                )
                assert active == 0
                res = await r_s.execute(
                    text("DELETE FROM public.outbox_events WHERE status = 'PUBLISHED' RETURNING id")
                )
                assert len(res.all()) == 1
    finally:
        await mgr_retention.dispose()
        await mgr_rebuild_1.dispose()
        await mgr_rebuild_2.dispose()


@pytest.mark.skipif(not PG_URL, reason="Isolated PostgreSQL 17 URL not configured")
@pytest.mark.asyncio
async def test_pg_all_four_deletion_handlers_enforce_sequence_first_and_legacy_safety() -> None:
    manager = DatabaseManager(_pg_settings())
    await _clean_pg(manager)
    processor = DomainEventProcessor()

    ws_id, proj_id, issue_id, sprint_id = uuid4(), uuid4(), uuid4(), uuid4()
    t0 = datetime(2026, 12, 16, 15, 0, 0, tzinfo=timezone.utc)

    async def _send(env: DomainEventEnvelope) -> str:
        async with manager.session_factory() as s:
            res = await processor.process_envelope(env, s)
            return res.status

    try:
        # 1. Seed sequenced projections (seq=3) for Workspace, Project, Issue, Sprint
        assert await _send(DomainEventEnvelope(
            eventId=uuid4(), eventType="WORKSPACE_UPDATED", eventVersion=1,
            aggregateType="WORKSPACE", aggregateId=ws_id, aggregateSequence=3, occurredAt=t0,
            payload={"workspaceId": str(ws_id), "name": "WS Seq 3"},
        )) == "processed"
        assert await _send(DomainEventEnvelope(
            eventId=uuid4(), eventType="PROJECT_UPDATED", eventVersion=1,
            aggregateType="PROJECT", aggregateId=proj_id, aggregateSequence=3, occurredAt=t0,
            payload={"projectId": str(proj_id), "workspaceId": str(ws_id), "name": "Proj Seq 3"},
        )) == "processed"
        assert await _send(DomainEventEnvelope(
            eventId=uuid4(), eventType="ISSUE_UPDATED", eventVersion=1,
            aggregateType="ISSUE", aggregateId=issue_id, aggregateSequence=3, occurredAt=t0,
            payload={"issueId": str(issue_id), "workspaceId": str(ws_id), "projectId": str(proj_id), "title": "Iss Seq 3"},
        )) == "processed"
        assert await _send(DomainEventEnvelope(
            eventId=uuid4(), eventType="SPRINT_UPDATED", eventVersion=1,
            aggregateType="SPRINT", aggregateId=sprint_id, aggregateSequence=3, occurredAt=t0,
            payload={"sprintId": str(sprint_id), "workspaceId": str(ws_id), "projectId": str(proj_id), "name": "Spr Seq 3"},
        )) == "processed"

        # 2. Delayed UNSEQUENCED deletion (seq=None, even with future timestamp) MUST NOT delete sequenced projections,
        #    and MUST be recorded in processed_events so it won't loop.
        future_ts = t0 + timedelta(hours=4)
        for et, at, aid, pl in (
            ("WORKSPACE_DELETED", "WORKSPACE", ws_id, {"workspaceId": str(ws_id)}),
            ("PROJECT_DELETED", "PROJECT", proj_id, {"projectId": str(proj_id), "workspaceId": str(ws_id)}),
            ("ISSUE_DELETED", "ISSUE", issue_id, {"issueId": str(issue_id), "workspaceId": str(ws_id), "projectId": str(proj_id)}),
            ("SPRINT_DELETED", "SPRINT", sprint_id, {"sprintId": str(sprint_id), "workspaceId": str(ws_id), "projectId": str(proj_id)}),
        ):
            eid = uuid4()
            assert await _send(DomainEventEnvelope(
                eventId=eid, eventType=et, eventVersion=1,
                aggregateType=at, aggregateId=aid, aggregateSequence=None, occurredAt=future_ts, payload=pl,
            )) == "processed"
            assert await _send(DomainEventEnvelope(
                eventId=eid, eventType=et, eventVersion=1,
                aggregateType=at, aggregateId=aid, aggregateSequence=None, occurredAt=future_ts, payload=pl,
            )) == "duplicate"

        # 3. Older SEQUENCED deletion (seq=2 < 3) MUST NOT delete projections
        for et, at, aid, pl in (
            ("WORKSPACE_DELETED", "WORKSPACE", ws_id, {"workspaceId": str(ws_id)}),
            ("PROJECT_DELETED", "PROJECT", proj_id, {"projectId": str(proj_id), "workspaceId": str(ws_id)}),
            ("ISSUE_DELETED", "ISSUE", issue_id, {"issueId": str(issue_id), "workspaceId": str(ws_id), "projectId": str(proj_id)}),
            ("SPRINT_DELETED", "SPRINT", sprint_id, {"sprintId": str(sprint_id), "workspaceId": str(ws_id), "projectId": str(proj_id)}),
        ):
            assert await _send(DomainEventEnvelope(
                eventId=uuid4(), eventType=et, eventVersion=1,
                aggregateType=at, aggregateId=aid, aggregateSequence=2, occurredAt=future_ts, payload=pl,
            )) == "processed"

        async with manager.session_factory() as s:
            assert (await s.get(WorkspaceProjection, ws_id)).is_deleted is False
            assert (await s.get(ProjectProjection, proj_id)).is_deleted is False
            assert (await s.get(IssueProjection, issue_id)).is_deleted is False
            assert (await s.get(SprintProjection, sprint_id)).is_deleted is False

        # 4. Newer SEQUENCED deletion (seq=4 > 3) MUST delete each projection, and duplicate delivery is idempotent
        #    Also verify parent deletion (WORKSPACE_DELETED) does not cascade over newer sequenced child projections.
        child_proj_id = uuid4()
        assert await _send(DomainEventEnvelope(
            eventId=uuid4(), eventType="PROJECT_CREATED", eventVersion=1,
            aggregateType="PROJECT", aggregateId=child_proj_id, aggregateSequence=1, occurredAt=future_ts,
            payload={"projectId": str(child_proj_id), "workspaceId": str(ws_id), "name": "Child"},
        )) == "processed"

        for et, at, aid, pl in (
            ("WORKSPACE_DELETED", "WORKSPACE", ws_id, {"workspaceId": str(ws_id)}),
            ("PROJECT_DELETED", "PROJECT", proj_id, {"projectId": str(proj_id), "workspaceId": str(ws_id)}),
            ("ISSUE_DELETED", "ISSUE", issue_id, {"issueId": str(issue_id), "workspaceId": str(ws_id), "projectId": str(proj_id)}),
            ("SPRINT_DELETED", "SPRINT", sprint_id, {"sprintId": str(sprint_id), "workspaceId": str(ws_id), "projectId": str(proj_id)}),
        ):
            eid = uuid4()
            assert await _send(DomainEventEnvelope(
                eventId=eid, eventType=et, eventVersion=1,
                aggregateType=at, aggregateId=aid, aggregateSequence=4, occurredAt=t0, payload=pl,
            )) == "processed"
            assert await _send(DomainEventEnvelope(
                eventId=eid, eventType=et, eventVersion=1,
                aggregateType=at, aggregateId=aid, aggregateSequence=4, occurredAt=t0, payload=pl,
            )) == "duplicate"

        async with manager.session_factory() as s:
            ws_row = await s.get(WorkspaceProjection, ws_id)
            proj_row = await s.get(ProjectProjection, proj_id)
            iss_row = await s.get(IssueProjection, issue_id)
            spr_row = await s.get(SprintProjection, sprint_id)
            child_row = await s.get(ProjectProjection, child_proj_id)
            assert ws_row.is_deleted is True and ws_row.last_event_sequence == 4
            assert proj_row.is_deleted is True and proj_row.last_event_sequence == 4
            assert iss_row.is_deleted is True and iss_row.last_event_sequence == 4
            assert spr_row.is_deleted is True and spr_row.last_event_sequence == 4
            assert child_row.is_deleted is False and child_row.last_event_sequence == 1

        # 5. Unsequenced projection + legacy unsequenced deletion (both seq=None) -> accepted
        leg_ws, leg_proj, leg_iss, leg_spr = uuid4(), uuid4(), uuid4(), uuid4()
        assert await _send(DomainEventEnvelope(
            eventId=uuid4(), eventType="WORKSPACE_CREATED", eventVersion=1,
            aggregateType="WORKSPACE", aggregateId=leg_ws, aggregateSequence=None, occurredAt=t0,
            payload={"workspaceId": str(leg_ws), "name": "Leg WS"},
        )) == "processed"
        assert await _send(DomainEventEnvelope(
            eventId=uuid4(), eventType="PROJECT_CREATED", eventVersion=1,
            aggregateType="PROJECT", aggregateId=leg_proj, aggregateSequence=None, occurredAt=t0,
            payload={"projectId": str(leg_proj), "workspaceId": str(leg_ws), "name": "Leg Proj"},
        )) == "processed"
        assert await _send(DomainEventEnvelope(
            eventId=uuid4(), eventType="ISSUE_CREATED", eventVersion=1,
            aggregateType="ISSUE", aggregateId=leg_iss, aggregateSequence=None, occurredAt=t0,
            payload={"issueId": str(leg_iss), "workspaceId": str(leg_ws), "projectId": str(leg_proj), "status": "TODO"},
        )) == "processed"
        assert await _send(DomainEventEnvelope(
            eventId=uuid4(), eventType="SPRINT_CREATED", eventVersion=1,
            aggregateType="SPRINT", aggregateId=leg_spr, aggregateSequence=None, occurredAt=t0,
            payload={"sprintId": str(leg_spr), "workspaceId": str(leg_ws), "projectId": str(leg_proj), "name": "Leg Spr"},
        )) == "processed"

        for et, at, aid, pl in (
            ("WORKSPACE_DELETED", "WORKSPACE", leg_ws, {"workspaceId": str(leg_ws)}),
            ("PROJECT_DELETED", "PROJECT", leg_proj, {"projectId": str(leg_proj), "workspaceId": str(leg_ws)}),
            ("ISSUE_DELETED", "ISSUE", leg_iss, {"issueId": str(leg_iss), "workspaceId": str(leg_ws), "projectId": str(leg_proj)}),
            ("SPRINT_DELETED", "SPRINT", leg_spr, {"sprintId": str(leg_spr), "workspaceId": str(leg_ws), "projectId": str(leg_proj)}),
        ):
            assert await _send(DomainEventEnvelope(
                eventId=uuid4(), eventType=et, eventVersion=1,
                aggregateType=at, aggregateId=aid, aggregateSequence=None, occurredAt=t0 + timedelta(seconds=1), payload=pl,
            )) == "processed"

        async with manager.session_factory() as s:
            assert (await s.get(WorkspaceProjection, leg_ws)).is_deleted is True
            assert (await s.get(ProjectProjection, leg_proj)).is_deleted is True
            assert (await s.get(IssueProjection, leg_iss)).is_deleted is True
            assert (await s.get(SprintProjection, leg_spr)).is_deleted is True
    finally:
        await manager.dispose()


# ---------------------------------------------------------------------------
# 4. Phase 16.22V: Explicit Same-Database Topology Enforcement
# ---------------------------------------------------------------------------


def test_pg_database_identity_comparison_handles_nullable_server_fields() -> None:
    base = PgDatabaseIdentity("devpulse", 16384, "127.0.0.1", 5432, "7300000000000000001")
    same_via_loopback_alias = PgDatabaseIdentity("devpulse", 16384, "::1", 5432, "7300000000000000001")
    same_via_unix_socket = PgDatabaseIdentity("devpulse", 16384, None, None, "7300000000000000001")
    diff_db_same_server = PgDatabaseIdentity("devpulse_other", 16385, "127.0.0.1", 5432, "7300000000000000001")
    diff_server_same_db = PgDatabaseIdentity("devpulse", 16384, "127.0.0.1", 5433, "7300000000000000002")
    no_sysid_unix = PgDatabaseIdentity("devpulse", 16384, None, None, None)

    assert base.is_same_database(same_via_loopback_alias) is True
    assert base.is_same_database(same_via_unix_socket) is True
    assert base.is_same_database(diff_db_same_server) is False
    assert base.is_same_database(diff_server_same_db) is False
    assert no_sysid_unix.is_same_database(no_sysid_unix) is False


@pytest.mark.skipif(not PG_URL, reason="Isolated PostgreSQL 17 URL not configured")
@pytest.mark.asyncio
async def test_pg_same_database_topology_accepted_for_shared_and_separate_engines() -> None:
    # 1. Shared engine (primary_database_url empty)
    shared_mgr = DatabaseManager(_pg_settings())
    await _clean_pg(shared_mgr)
    try:
        assert shared_mgr._separate_primary_engine is False
        run1 = await AnalyticsRebuildService(_pg_settings(), shared_mgr).start_rebuild(
            triggered_by="test-shared-engine"
        )
        assert run1.status == "COMPLETED"
    finally:
        await shared_mgr.dispose()

    # 2. Separate engines pointing to the EXACT SAME PostgreSQL database (via 127.0.0.1 alias)
    alias_primary_url = PG_URL.replace("localhost", "127.0.0.1")
    if alias_primary_url == PG_URL:
        alias_primary_url = f"{PG_URL}?application_name=primary_alias"
    sep_settings = _pg_settings(primary_url=alias_primary_url)
    sep_mgr = DatabaseManager(sep_settings)
    try:
        assert sep_mgr._separate_primary_engine is True
        run2 = await AnalyticsRebuildService(sep_settings, sep_mgr).start_rebuild(
            triggered_by="test-separate-engines-same-db"
        )
        assert run2.status == "COMPLETED"
    finally:
        await sep_mgr.dispose()


@pytest.mark.skipif(not PG_URL, reason="Isolated PostgreSQL 17 URL not configured")
@pytest.mark.asyncio
async def test_pg_separate_database_on_same_server_rejected_without_state_change_or_lock() -> None:
    base_mgr = DatabaseManager(_pg_settings())
    await _clean_pg(base_mgr)

    other_db_name = f"devpulse_other_{uuid4().hex[:6]}"
    base_prefix, base_db_part = PG_URL.rsplit("/", 1)
    base_db_name = base_db_part.split("?")[0]
    other_url = f"{base_prefix}/{other_db_name}"

    # Create a second database on the isolated PostgreSQL 17 server
    async with base_mgr.engine.connect() as conn:
        autocommit_conn = await conn.execution_options(isolation_level="AUTOCOMMIT")
        await autocommit_conn.execute(text(f'CREATE DATABASE "{other_db_name}"'))

    bad_settings = _pg_settings(primary_url=other_url)
    bad_mgr = DatabaseManager(bad_settings)
    svc = AnalyticsRebuildService(bad_settings, bad_mgr)

    try:
        # Hold the coordination advisory lock on another connection: topology validation MUST fail
        # immediately BEFORE attempting to acquire the advisory lock or inserting any RebuildRun.
        async with base_mgr.session_factory() as lock_sess:
            async with lock_sess.begin():
                await lock_sess.execute(
                    text("SELECT pg_advisory_xact_lock(hashtext('devpulse_outbox_retention_rebuild'))")
                )
                with pytest.raises(RebuildTopologyError, match="Unsupported separate-database topology"):
                    await asyncio.wait_for(
                        svc.start_rebuild(triggered_by="test-diff-db-same-server"),
                        timeout=3.0,
                    )

        async with base_mgr.session_factory() as s:
            run_count = await s.scalar(text("SELECT COUNT(*) FROM analytics.rebuild_runs"))
            assert run_count == 0
    finally:
        await bad_mgr.dispose()
        async with base_mgr.engine.connect() as conn:
            autocommit_conn = await conn.execution_options(isolation_level="AUTOCOMMIT")
            await autocommit_conn.execute(text(f'DROP DATABASE IF EXISTS "{other_db_name}" WITH (FORCE)'))
        await base_mgr.dispose()


@pytest.mark.skipif(not PG_URL or not PG2_URL, reason="Two isolated PostgreSQL 17 URLs not configured")
@pytest.mark.asyncio
async def test_pg_different_postgresql_servers_rejected_without_state_change() -> None:
    base_mgr = DatabaseManager(_pg_settings())
    await _clean_pg(base_mgr)
    diff_server_settings = _pg_settings(primary_url=PG2_URL)
    diff_server_mgr = DatabaseManager(diff_server_settings)
    svc = AnalyticsRebuildService(diff_server_settings, diff_server_mgr)

    try:
        with pytest.raises(RebuildTopologyError, match="Unsupported separate-database topology"):
            await svc.start_rebuild(triggered_by="test-diff-server")

        async with base_mgr.session_factory() as s:
            run_count = await s.scalar(text("SELECT COUNT(*) FROM analytics.rebuild_runs"))
            assert run_count == 0
    finally:
        await diff_server_mgr.dispose()
        await base_mgr.dispose()


@pytest.mark.skipif(not PG_URL, reason="Isolated PostgreSQL 17 URL not configured")
@pytest.mark.asyncio
async def test_pg_identity_lookup_failure_rejected_without_state_change() -> None:
    base_mgr = DatabaseManager(_pg_settings())
    await _clean_pg(base_mgr)
    unreachable_url = "postgresql+asyncpg://devpulse_user:devpulse_dev_password@127.0.0.1:59999/devpulse"
    bad_settings = _pg_settings(primary_url=unreachable_url)
    bad_mgr = DatabaseManager(bad_settings)
    svc = AnalyticsRebuildService(bad_settings, bad_mgr)

    try:
        with pytest.raises(RebuildTopologyError, match="Cannot verify same-database topology"):
            await svc.start_rebuild(triggered_by="test-unreachable-primary")

        async with base_mgr.session_factory() as s:
            run_count = await s.scalar(text("SELECT COUNT(*) FROM analytics.rebuild_runs"))
            assert run_count == 0
    finally:
        await bad_mgr.dispose()
        await base_mgr.dispose()
