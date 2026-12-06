import json
from datetime import datetime, timezone
from uuid import uuid4

from sqlalchemy import func, select

from consumers.rabbitmq_consumer import RabbitMQAnalyticsConsumer
from core.config import Settings
from db.models import IssueProjection, ProcessedEvent
from db.session import DatabaseManager
from events.processor import DomainEventProcessor


class FakeIncomingMessage:
    def __init__(self, body: bytes, message_id: str | None = None) -> None:
        self.body = body
        self.message_id = message_id or str(uuid4())
        self.acked = False
        self.rejected = False
        self.requeue: bool | None = None

    async def ack(self) -> None:
        self.acked = True

    async def reject(self, requeue: bool = False) -> None:
        self.rejected = True
        self.requeue = requeue


async def test_consumer_acks_only_after_commit_and_handles_duplicates(
    test_settings: Settings, db_manager: DatabaseManager
) -> None:
    consumer = RabbitMQAnalyticsConsumer(test_settings, db_manager)
    event_id = str(uuid4())
    issue_id = str(uuid4())
    payload = {
        "eventId": event_id,
        "eventType": "ISSUE_CREATED",
        "eventVersion": 1,
        "aggregateType": "issue",
        "aggregateId": issue_id,
        "occurredAt": datetime.now(timezone.utc).isoformat(),
        "payload": {
            "issueId": issue_id,
            "workspaceId": str(uuid4()),
            "projectId": str(uuid4()),
            "issueKey": "DEV-100",
            "title": "RabbitMQ test issue",
            "status": "TODO",
            "priority": "MEDIUM",
        },
    }
    raw = json.dumps(payload).encode("utf-8")
    msg1 = FakeIncomingMessage(raw, message_id=event_id)
    msg2 = FakeIncomingMessage(raw, message_id=event_id)

    await consumer.handle_message(msg1)  # type: ignore[arg-type]
    await consumer.handle_message(msg2)  # type: ignore[arg-type]

    assert msg1.acked is True and msg1.rejected is False
    assert msg2.acked is True and msg2.rejected is False
    assert consumer.state.processed_count == 1
    assert consumer.state.duplicate_count == 1

    async with db_manager.session_factory() as session:
        issue_count = await session.scalar(select(func.count()).select_from(IssueProjection))
    assert issue_count == 1


async def test_consumer_dead_letters_invalid_payload(
    test_settings: Settings, db_manager: DatabaseManager
) -> None:
    consumer = RabbitMQAnalyticsConsumer(test_settings, db_manager)
    msg = FakeIncomingMessage(b"{not-valid-json")

    await consumer.handle_message(msg)  # type: ignore[arg-type]

    assert msg.acked is False
    assert msg.rejected is True
    assert msg.requeue is False
    assert consumer.state.dead_lettered_count == 1


async def test_consumer_retries_transient_error_and_rolls_back_before_dlq(
    test_settings: Settings, db_manager: DatabaseManager
) -> None:
    class FailingProcessor(DomainEventProcessor):
        def __init__(self) -> None:
            self.calls = 0

        async def process_raw_bytes(self, raw_body: bytes, session):
            self.calls += 1
            raise RuntimeError("transient DB outage")

    failing = FailingProcessor()
    consumer = RabbitMQAnalyticsConsumer(test_settings, db_manager, processor=failing)
    msg = FakeIncomingMessage(b"{}")

    await consumer.handle_message(msg)  # type: ignore[arg-type]

    # 1 initial attempt + 2 configured retries = 3 calls
    assert failing.calls == 3
    assert msg.acked is False
    assert msg.rejected is True
    assert msg.requeue is False
    assert consumer.state.dead_lettered_count == 1

    async with db_manager.session_factory() as session:
        proc_count = await session.scalar(select(func.count()).select_from(ProcessedEvent))
    assert proc_count == 0


async def test_consumer_graceful_shutdown_waits_for_inflight_ack_before_closing(
    test_settings: Settings, db_manager: DatabaseManager
) -> None:
    import asyncio

    events_log: list[str] = []
    handler_started = asyncio.Event()
    allow_commit = asyncio.Event()

    class BlockingProcessor(DomainEventProcessor):
        async def process_raw_bytes(self, raw_body: bytes, session):
            handler_started.set()
            await allow_commit.wait()
            return await super().process_raw_bytes(raw_body, session)

    class FakeQueue:
        async def cancel(self, tag: str) -> None:
            events_log.append(f"queue.cancel:{tag}")

    class FakeChannel:
        is_closed = False

        async def close(self) -> None:
            self.is_closed = True
            events_log.append("channel.close")

    class FakeConnection:
        is_closed = False

        async def close(self) -> None:
            self.is_closed = True
            events_log.append("connection.close")

    class RecordingMessage(FakeIncomingMessage):
        async def ack(self) -> None:
            await super().ack()
            events_log.append("message.ack")

    test_settings.rabbitmq_shutdown_timeout_seconds = 5.0
    consumer = RabbitMQAnalyticsConsumer(
        test_settings, db_manager, processor=BlockingProcessor()
    )
    consumer._queue = FakeQueue()  # type: ignore[assignment]
    consumer._channel = FakeChannel()  # type: ignore[assignment]
    consumer._connection = FakeConnection()  # type: ignore[assignment]
    consumer._consumer_tag = "tag-1"
    consumer.state.connected = True
    consumer.state.consuming = True

    event_id = str(uuid4())
    issue_id = str(uuid4())
    raw = json.dumps(
        {
            "eventId": event_id,
            "eventType": "ISSUE_CREATED",
            "eventVersion": 1,
            "aggregateType": "issue",
            "aggregateId": issue_id,
            "occurredAt": datetime.now(timezone.utc).isoformat(),
            "payload": {
                "issueId": issue_id,
                "workspaceId": str(uuid4()),
                "projectId": str(uuid4()),
                "issueKey": "DEV-200",
                "title": "Graceful shutdown",
                "status": "TODO",
            },
        }
    ).encode("utf-8")
    msg = RecordingMessage(raw, message_id=event_id)

    handler_task = asyncio.create_task(consumer.handle_message(msg))  # type: ignore[arg-type]
    await handler_started.wait()

    stop_task = asyncio.create_task(consumer.stop())
    await asyncio.sleep(0.05)

    # Consumer cancelled, but channel/connection remain open while handler is in-flight
    assert "queue.cancel:tag-1" in events_log
    assert "channel.close" not in events_log
    assert "connection.close" not in events_log

    allow_commit.set()
    await asyncio.gather(handler_task, stop_task)

    assert msg.acked is True
    assert events_log.index("message.ack") < events_log.index("channel.close")
    assert events_log.index("channel.close") < events_log.index("connection.close")


async def test_consumer_shutdown_timeout_closes_connection_for_redelivery(
    test_settings: Settings, db_manager: DatabaseManager
) -> None:
    import asyncio

    handler_started = asyncio.Event()
    never_finishes = asyncio.Event()
    closed = {"channel": False, "connection": False}

    class StuckProcessor(DomainEventProcessor):
        async def process_raw_bytes(self, raw_body: bytes, session):
            handler_started.set()
            await never_finishes.wait()

    class FakeQueue:
        async def cancel(self, tag: str) -> None:
            return None

    class FakeChannel:
        is_closed = False

        async def close(self) -> None:
            self.is_closed = True
            closed["channel"] = True

    class FakeConnection:
        is_closed = False

        async def close(self) -> None:
            self.is_closed = True
            closed["connection"] = True

    test_settings.rabbitmq_shutdown_timeout_seconds = 0.05
    consumer = RabbitMQAnalyticsConsumer(
        test_settings, db_manager, processor=StuckProcessor()
    )
    consumer._queue = FakeQueue()  # type: ignore[assignment]
    consumer._channel = FakeChannel()  # type: ignore[assignment]
    consumer._connection = FakeConnection()  # type: ignore[assignment]
    consumer._consumer_tag = "tag-2"

    msg = FakeIncomingMessage(b"{}")
    handler_task = asyncio.create_task(consumer.handle_message(msg))  # type: ignore[arg-type]
    await handler_started.wait()

    await consumer.stop()
    await asyncio.gather(handler_task, return_exceptions=True)

    assert closed["channel"] is True
    assert closed["connection"] is True
    assert msg.acked is False
    assert msg.rejected is False


async def test_consumer_repeated_stop_is_idempotent(
    test_settings: Settings, db_manager: DatabaseManager
) -> None:
    consumer = RabbitMQAnalyticsConsumer(test_settings, db_manager)
    await consumer.stop()
    await consumer.stop()
    assert consumer.state.consuming is False
    assert consumer.state.connected is False
