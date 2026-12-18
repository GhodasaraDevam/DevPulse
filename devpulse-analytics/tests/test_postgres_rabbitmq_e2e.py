import asyncio
import json
import os
from datetime import datetime, timedelta, timezone
from uuid import uuid4

import aio_pika
import pytest
from sqlalchemy import select, text

from consumers.rabbitmq_consumer import RabbitMQAnalyticsConsumer
from core.config import Settings
from core.metrics import AnalyticsMetrics
from db.models import IssueProjection, ProcessedEvent
from db.session import DatabaseManager
from events.processor import DomainEventProcessor
from services.rebuild_service import AnalyticsRebuildService
from services.reconciliation_service import AnalyticsReconciliationService

PG_URL = os.environ.get("DEVPULSE_ANALYTICS_E2E_PG_URL", "")
RMQ_URL = os.environ.get("DEVPULSE_ANALYTICS_E2E_RMQ_URL", "")

pytestmark = pytest.mark.skipif(
    not (PG_URL and RMQ_URL),
    reason="Isolated PostgreSQL 17 and RabbitMQ 4 E2E URLs not configured",
)


@pytest.mark.asyncio
async def test_e2e_postgres_rabbitmq_consume_dlq_rebuild_and_reconcile() -> None:
    suffix = uuid4().hex[:8]
    settings = Settings(
        app_env="test",
        database_url=PG_URL,
        database_schema="analytics",
        primary_database_schema="public",
        rabbitmq_url=RMQ_URL,
        rabbitmq_exchange=f"devpulse.e2e.events.{suffix}",
        rabbitmq_queue=f"devpulse.e2e.analytics.{suffix}",
        rabbitmq_dlx=f"devpulse.e2e.dlx.{suffix}",
        rabbitmq_dlq=f"devpulse.e2e.dlq.{suffix}",
        rabbitmq_dlq_routing_key=f"devpulse.e2e.dead.{suffix}",
        rabbitmq_routing_keys="devpulse.issue.*,devpulse.project.*,devpulse.workspace.*,devpulse.sprint.*",
        rabbitmq_consumer_enabled=True,
        rabbitmq_max_retries=1,
        rabbitmq_retry_backoff_seconds=0.05,
        jwt_secret="devpulse-test-jwt-secret-key-at-least-32-bytes",
        jwt_issuer="devpulse-backend",
    )

    manager = DatabaseManager(settings)
    cutover_lock = asyncio.Lock()
    metrics = AnalyticsMetrics()
    processor = DomainEventProcessor(cutover_lock=cutover_lock)
    consumer = RabbitMQAnalyticsConsumer(settings, manager, processor=processor, metrics=metrics)

    ws_id, proj_id, issue_id = uuid4(), uuid4(), uuid4()
    valid_event_id = uuid4()
    now = datetime.now(timezone.utc)

    try:
        await consumer.start()

        conn = await aio_pika.connect_robust(RMQ_URL)
        try:
            channel = await conn.channel()
            exchange = await channel.get_exchange(settings.rabbitmq_exchange)

            # 1. Publish valid ISSUE_CREATED event + duplicate
            valid_body = json.dumps(
                {
                    "eventId": str(valid_event_id),
                    "eventType": "ISSUE_CREATED",
                    "eventVersion": 1,
                    "aggregateType": "issue",
                    "aggregateId": str(issue_id),
                    "occurredAt": now.isoformat(),
                    "payload": {
                        "issueId": str(issue_id),
                        "workspaceId": str(ws_id),
                        "projectId": str(proj_id),
                        "issueKey": "E2E-1",
                        "title": "Real RMQ+PG E2E",
                        "status": "TODO",
                        "priority": "HIGH",
                    },
                }
            ).encode("utf-8")
            await exchange.publish(aio_pika.Message(body=valid_body), routing_key="devpulse.issue.created")
            await exchange.publish(aio_pika.Message(body=valid_body), routing_key="devpulse.issue.created")

            # 2. Publish unsupported eventVersion -> must route to DLQ
            bad_version_body = json.dumps(
                {
                    "eventId": str(uuid4()),
                    "eventType": "ISSUE_CREATED",
                    "eventVersion": 99,
                    "aggregateType": "issue",
                    "aggregateId": str(uuid4()),
                    "occurredAt": now.isoformat(),
                    "payload": {},
                }
            ).encode("utf-8")
            await exchange.publish(
                aio_pika.Message(body=bad_version_body), routing_key="devpulse.issue.created"
            )

            # Wait briefly for async consumer delivery
            for _ in range(40):
                if (
                    consumer.state.processed_count >= 1
                    and consumer.state.duplicate_count >= 1
                    and consumer.state.dead_lettered_count >= 1
                ):
                    break
                await asyncio.sleep(0.1)

            assert consumer.state.processed_count == 1
            assert consumer.state.duplicate_count == 1
            assert consumer.state.dead_lettered_count == 1

            dlq = await channel.get_queue(settings.rabbitmq_dlq)
            dlq_msg = await dlq.get(timeout=3.0)
            assert dlq_msg is not None
            await dlq_msg.ack()
        finally:
            await conn.close()

        # Verify PostgreSQL analytics projection & processed_events
        async with manager.session_factory() as session:
            assert await session.get(ProcessedEvent, valid_event_id) is not None
            proj_issue = await session.get(IssueProjection, issue_id)
            assert proj_issue is not None
            assert proj_issue.title == "Real RMQ+PG E2E"

        # Seed authoritative primary domain tables in PostgreSQL `public` schema and test Rebuild + Reconcile
        user_id = uuid4()
        async with manager.primary_session_factory() as p_session:
            async with p_session.begin():
                await p_session.execute(
                    text(
                        "INSERT INTO public.users (id, full_name, email, password_hash) "
                        "VALUES (:id, 'E2E User', :email, 'hash')"
                    ),
                    {"id": user_id, "email": f"e2e-{suffix}@devpulse.local"},
                )
                await p_session.execute(
                    text(
                        "INSERT INTO public.workspaces (id, name, slug, created_by) "
                        "VALUES (:id, 'E2E WS', :slug, :cb)"
                    ),
                    {"id": ws_id, "slug": f"e2e-ws-{suffix}", "cb": user_id},
                )
                await p_session.execute(
                    text(
                        "INSERT INTO public.projects (id, workspace_id, name, project_key, status, created_by) "
                        "VALUES (:id, :ws, 'E2E Proj', :pk, 'ACTIVE', :cb)"
                    ),
                    {"id": proj_id, "ws": ws_id, "pk": f"E2E{suffix[:4].upper()}", "cb": user_id},
                )
                await p_session.execute(
                    text(
                        "INSERT INTO public.issues (id, project_id, issue_key, title, issue_type, status, priority, reporter_id, updated_at) "
                        "VALUES (:id, :pid, 'E2E-1', 'Updated In Primary', 'TASK', 'IN_PROGRESS', 'CRITICAL', :rep, :ua)"
                    ),
                    {
                        "id": issue_id,
                        "pid": proj_id,
                        "rep": user_id,
                        "ua": now + timedelta(seconds=1),
                    },
                )

        rec_svc = AnalyticsReconciliationService(settings, manager, metrics=metrics)
        before_report = await rec_svc.reconcile(workspace_id=ws_id)
        assert before_report.total_discrepancies >= 1

        rebuild_svc = AnalyticsRebuildService(
            settings, manager, cutover_lock=cutover_lock, metrics=metrics
        )
        run = await rebuild_svc.start_rebuild(workspace_id=ws_id, triggered_by="e2e-test")
        assert run.status == "COMPLETED"

        after_report = await rec_svc.reconcile(workspace_id=ws_id)
        assert after_report.scan_status == "COMPLETED"
        assert after_report.total_discrepancies == 0
    finally:
        await consumer.stop()
        # Clean up ephemeral RabbitMQ exchange/queues
        try:
            conn = await aio_pika.connect_robust(RMQ_URL)
            ch = await conn.channel()
            await ch.queue_delete(settings.rabbitmq_queue, if_empty=False, if_unused=False)
            await ch.queue_delete(settings.rabbitmq_dlq, if_empty=False, if_unused=False)
            await ch.exchange_delete(settings.rabbitmq_exchange, if_unused=False)
            await ch.exchange_delete(settings.rabbitmq_dlx, if_unused=False)
            await conn.close()
        except Exception:
            pass
        await manager.dispose()
