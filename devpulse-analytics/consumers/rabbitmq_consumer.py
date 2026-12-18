import asyncio
import logging
import time
from dataclasses import asdict, dataclass
from datetime import datetime, timezone
from typing import Any

import aio_pika
from aio_pika import ExchangeType
from aio_pika.abc import (
    AbstractChannel,
    AbstractIncomingMessage,
    AbstractQueue,
    AbstractRobustConnection,
)

from core.config import Settings
from core.logging import normalize_request_id, request_id_var
from core.metrics import AnalyticsMetrics
from db.session import DatabaseManager
from events.processor import (
    DomainEventProcessor,
    InvalidEventPayloadError,
    UnsupportedEventVersionError,
)

logger = logging.getLogger(__name__)


@dataclass
class ConsumerHealthState:
    enabled: bool
    connected: bool = False
    consuming: bool = False
    queue: str = ""
    exchange: str = ""
    last_message_at: str | None = None
    last_error: str | None = None
    processed_count: int = 0
    duplicate_count: int = 0
    ignored_count: int = 0
    dead_lettered_count: int = 0

    def to_dict(self) -> dict[str, Any]:
        return asdict(self)


class RabbitMQAnalyticsConsumer:
    """Asynchronous RabbitMQ consumer with manual ack, bounded retries, and DLQ rejection."""

    def __init__(
        self,
        settings: Settings,
        db_manager: DatabaseManager,
        processor: DomainEventProcessor | None = None,
        metrics: AnalyticsMetrics | None = None,
    ) -> None:
        self._settings = settings
        self._db_manager = db_manager
        self._processor = processor or DomainEventProcessor()
        self._metrics = metrics or AnalyticsMetrics()
        self._connection: AbstractRobustConnection | None = None
        self._channel: AbstractChannel | None = None
        self._queue: AbstractQueue | None = None
        self._consumer_tag: str | None = None
        self._stop_event = asyncio.Event()
        self._stop_lock = asyncio.Lock()
        self._stopping = False
        self._in_flight_tasks: set[asyncio.Task[Any]] = set()
        self.state = ConsumerHealthState(
            enabled=settings.rabbitmq_consumer_enabled,
            queue=settings.rabbitmq_queue,
            exchange=settings.rabbitmq_exchange,
        )

    async def start(self) -> None:
        if not self._settings.rabbitmq_consumer_enabled:
            logger.info("RabbitMQ analytics consumer is disabled by configuration")
            return

        self._stop_event.clear()
        self._stopping = False
        self._connection = await aio_pika.connect_robust(self._settings.rabbitmq_url)
        self._channel = await self._connection.channel()
        await self._channel.set_qos(prefetch_count=self._settings.rabbitmq_prefetch_count)

        exchange = await self._channel.declare_exchange(
            self._settings.rabbitmq_exchange,
            ExchangeType.TOPIC,
            durable=True,
        )
        dlx = await self._channel.declare_exchange(
            self._settings.rabbitmq_dlx,
            ExchangeType.DIRECT,
            durable=True,
        )
        dlq = await self._channel.declare_queue(
            self._settings.rabbitmq_dlq,
            durable=True,
        )
        await dlq.bind(dlx, routing_key=self._settings.rabbitmq_dlq_routing_key)

        self._queue = await self._channel.declare_queue(
            self._settings.rabbitmq_queue,
            durable=True,
            arguments={
                "x-dead-letter-exchange": self._settings.rabbitmq_dlx,
                "x-dead-letter-routing-key": self._settings.rabbitmq_dlq_routing_key,
            },
        )
        for routing_key in self._settings.routing_keys_list:
            await self._queue.bind(exchange, routing_key=routing_key)

        self._consumer_tag = await self._queue.consume(self.handle_message, no_ack=False)
        self.state.connected = True
        self.state.consuming = True
        self.state.last_error = None
        logger.info(
            "Started RabbitMQ analytics consumer",
            extra={
                "queue": self._settings.rabbitmq_queue,
                "exchange": self._settings.rabbitmq_exchange,
                "routing_keys": self._settings.routing_keys_list,
            },
        )

    async def stop(self) -> None:
        async with self._stop_lock:
            self._stopping = True
            self._stop_event.set()
            self.state.consuming = False

            # 1. Stop accepting new deliveries first.
            if self._queue is not None and self._consumer_tag is not None:
                try:
                    await self._queue.cancel(self._consumer_tag)
                except Exception as exc:
                    logger.warning("Failed to cancel RabbitMQ consumer tag: %s", exc)
                finally:
                    self._consumer_tag = None

            # 2. Drain already-running handlers up to the bounded shutdown timeout
            #    before closing the channel/connection so completed messages can ack.
            pending = [t for t in self._in_flight_tasks if not t.done()]
            timed_out: set[asyncio.Task[Any]] = set()
            if pending:
                done, not_done = await asyncio.wait(
                    pending,
                    timeout=self._settings.rabbitmq_shutdown_timeout_seconds,
                )
                for task in done:
                    if not task.cancelled():
                        exc = task.exception()
                        if exc is not None:
                            logger.error("In-flight consumer task failed during shutdown: %s", exc)
                if not_done:
                    timed_out = not_done
                    logger.warning(
                        "Timed out waiting for %d in-flight message handler(s); "
                        "closing RabbitMQ connection for broker redelivery",
                        len(not_done),
                    )

            # 3. Close channel and connection safely.
            if self._channel is not None and not self._channel.is_closed:
                try:
                    await self._channel.close()
                except Exception as exc:
                    logger.warning("Failed to close RabbitMQ channel: %s", exc)
            if self._connection is not None and not self._connection.is_closed:
                try:
                    await self._connection.close()
                except Exception as exc:
                    logger.warning("Failed to close RabbitMQ connection: %s", exc)

            # 4. Cancel any timed-out tasks after connection closure so no pending
            #    tasks or unhandled exceptions leak.
            if timed_out:
                for task in timed_out:
                    task.cancel()
                await asyncio.gather(*timed_out, return_exceptions=True)

            self._channel = None
            self._connection = None
            self._queue = None
            self.state.connected = False
            logger.info("Stopped RabbitMQ analytics consumer")

    async def handle_message(self, message: AbstractIncomingMessage) -> None:
        if self._stopping:
            await message.reject(requeue=True)
            return

        current_task = asyncio.current_task()
        if current_task is not None:
            self._in_flight_tasks.add(current_task)

        raw_req_id = None
        if getattr(message, "headers", None):
            header_val = message.headers.get("requestId") or message.headers.get("X-Request-Id")
            if header_val is not None:
                raw_req_id = str(header_val)
        token = request_id_var.set(normalize_request_id(raw_req_id))
        try:
            await self._process_message_with_retries(message)
        finally:
            request_id_var.reset(token)
            if current_task is not None:
                self._in_flight_tasks.discard(current_task)

    async def _safe_reject(self, message: AbstractIncomingMessage, *, requeue: bool) -> None:
        try:
            await message.reject(requeue=requeue)
        except Exception as exc:
            logger.warning("Failed to reject RabbitMQ message: %s", exc)

    async def _process_message_with_retries(self, message: AbstractIncomingMessage) -> None:
        max_retries = self._settings.rabbitmq_max_retries
        backoff = self._settings.rabbitmq_retry_backoff_seconds
        started = time.monotonic()

        for attempt in range(max_retries + 1):
            try:
                async with self._db_manager.session_factory() as session:
                    result = await self._processor.process_raw_bytes(message.body, session)

                try:
                    await message.ack()
                except Exception as ack_exc:
                    logger.warning(
                        "Failed to ack RabbitMQ message after DB commit (will rely on idempotency on redelivery): %s",
                        ack_exc,
                        extra={"event_id": result.event_id, "event_type": result.event_type},
                    )
                duration = time.monotonic() - started
                now_utc = datetime.now(timezone.utc)
                lag_seconds = (
                    max(0.0, (now_utc - result.occurred_at).total_seconds())
                    if result.occurred_at is not None
                    else None
                )
                self._metrics.record_consumed(result.status, duration, lag_seconds=lag_seconds)
                self.state.last_message_at = now_utc.isoformat()
                self.state.last_error = None
                if result.status == "processed":
                    self.state.processed_count += 1
                elif result.status == "duplicate":
                    self.state.duplicate_count += 1
                else:
                    self.state.ignored_count += 1
                return

            except UnsupportedEventVersionError as exc:
                logger.warning(
                    "Dead-lettering unsupported event version",
                    extra={"error": str(exc), "message_id": message.message_id},
                )
                self._metrics.record_invalid("unsupported_version")
                self._metrics.record_dead_letter("unsupported_version")
                await self._safe_reject(message, requeue=False)
                self.state.dead_lettered_count += 1
                self.state.last_error = str(exc)
                return

            except InvalidEventPayloadError as exc:
                logger.warning(
                    "Dead-lettering invalid event payload",
                    extra={"error": str(exc), "message_id": message.message_id},
                )
                self._metrics.record_invalid("malformed")
                self._metrics.record_dead_letter("invalid")
                await self._safe_reject(message, requeue=False)
                self.state.dead_lettered_count += 1
                self.state.last_error = str(exc)
                return

            except Exception as exc:
                self.state.last_error = str(exc)
                if attempt < max_retries and not self._stop_event.is_set():
                    self._metrics.record_retry()
                    delay = backoff * (2**attempt)
                    logger.warning(
                        "Transient failure processing message; retrying",
                        extra={
                            "attempt": attempt + 1,
                            "max_retries": max_retries,
                            "delay_seconds": delay,
                            "error": str(exc),
                        },
                    )
                    if delay > 0:
                        await asyncio.sleep(delay)
                    continue

                logger.error(
                    "Retries exhausted; dead-lettering message",
                    extra={"attempts": attempt + 1, "error": str(exc)},
                )
                self._metrics.record_dead_letter("retries_exhausted")
                await self._safe_reject(message, requeue=False)
                self.state.dead_lettered_count += 1
                return
