import asyncio
import logging
from contextlib import nullcontext
from dataclasses import dataclass
from datetime import datetime
from typing import Literal

from pydantic import ValidationError
from sqlalchemy import text
from sqlalchemy.ext.asyncio import AsyncSession

from events.schemas import (
    EVENT_PAYLOAD_MODELS,
    DomainEventEnvelope,
    SUPPORTED_EVENT_TYPES,
    SUPPORTED_EVENT_VERSIONS,
)
from repositories.event_repository import EventProjectionRepository

logger = logging.getLogger(__name__)


class InvalidEventPayloadError(Exception):
    """Raised when an event envelope or payload cannot be validated."""


class UnsupportedEventVersionError(InvalidEventPayloadError):
    """Raised when an event carries an unsupported eventVersion."""


@dataclass(frozen=True)
class EventProcessResult:
    status: Literal["processed", "duplicate", "ignored"]
    event_id: str
    event_type: str
    occurred_at: datetime | None = None


class DomainEventProcessor:
    """Validates and applies domain events idempotently inside a single DB transaction."""

    def __init__(self, cutover_lock: asyncio.Lock | None = None) -> None:
        self._cutover_lock = cutover_lock

    async def process_raw_bytes(
        self, raw_body: bytes, session: AsyncSession
    ) -> EventProcessResult:
        try:
            envelope = DomainEventEnvelope.model_validate_json(raw_body)
        except ValidationError as exc:
            raise InvalidEventPayloadError(f"Invalid event envelope: {exc}") from exc
        return await self.process_envelope(envelope, session)

    async def _acquire_pg_shared_cutover_lock(self, session: AsyncSession) -> None:
        bind = session.get_bind()
        if bind is not None and bind.dialect.name == "postgresql":
            await session.execute(
                text("SELECT pg_advisory_xact_lock_shared(hashtext('devpulse_analytics_cutover'))")
            )

    async def _acquire_pg_aggregate_lock(
        self, session: AsyncSession, aggregate_type: str, aggregate_id: str
    ) -> None:
        bind = session.get_bind()
        if bind is not None and bind.dialect.name == "postgresql":
            await session.execute(
                text("SELECT pg_advisory_xact_lock(hashtext(:agg_type), hashtext(:agg_id))"),
                {"agg_type": aggregate_type, "agg_id": aggregate_id},
            )

    async def process_envelope(
        self, envelope: DomainEventEnvelope, session: AsyncSession
    ) -> EventProcessResult:
        if envelope.eventVersion not in SUPPORTED_EVENT_VERSIONS:
            raise UnsupportedEventVersionError(
                f"Unsupported eventVersion={envelope.eventVersion} for eventType={envelope.eventType}"
            )

        event_type = envelope.eventType
        lock_ctx = self._cutover_lock if self._cutover_lock is not None else nullcontext()

        if event_type not in SUPPORTED_EVENT_TYPES:
            async with lock_ctx:
                async with session.begin():
                    await self._acquire_pg_shared_cutover_lock(session)
                    repo = EventProjectionRepository(session)
                    inserted = await repo.try_record_processed_event(envelope)
            if not inserted:
                return EventProcessResult("duplicate", str(envelope.eventId), event_type, envelope.occurredAt)
            logger.debug(
                "Ignored unsupported domain event",
                extra={"event_id": str(envelope.eventId), "event_type": event_type},
            )
            return EventProcessResult("ignored", str(envelope.eventId), event_type, envelope.occurredAt)

        payload_cls = EVENT_PAYLOAD_MODELS[event_type]
        try:
            parsed_payload = payload_cls.model_validate(envelope.payload)
        except ValidationError as exc:
            raise InvalidEventPayloadError(
                f"Invalid payload for {event_type}: {exc}"
            ) from exc

        async with lock_ctx:
            async with session.begin():
                await self._acquire_pg_shared_cutover_lock(session)
                await self._acquire_pg_aggregate_lock(
                    session, envelope.aggregateType, str(envelope.aggregateId)
                )
                repo = EventProjectionRepository(session)
                inserted = await repo.try_record_processed_event(envelope)
                if not inserted:
                    logger.info(
                        "Skipped duplicate domain event",
                        extra={"event_id": str(envelope.eventId), "event_type": event_type},
                    )
                    return EventProcessResult("duplicate", str(envelope.eventId), event_type, envelope.occurredAt)

                await self._dispatch(repo, envelope, parsed_payload)

        logger.info(
            "Processed domain event",
            extra={
                "event_id": str(envelope.eventId),
                "event_type": event_type,
                "aggregate_id": str(envelope.aggregateId),
            },
        )
        return EventProcessResult("processed", str(envelope.eventId), event_type, envelope.occurredAt)

    async def _dispatch(
        self,
        repo: EventProjectionRepository,
        envelope: DomainEventEnvelope,
        payload: object,
    ) -> None:
        et = envelope.eventType
        if et in ("WORKSPACE_CREATED", "WORKSPACE_UPDATED", "WORKSPACE_DELETED"):
            await repo.apply_workspace_event(envelope, payload)  # type: ignore[arg-type]
        elif et == "PROJECT_CREATED":
            await repo.apply_project_created(envelope, payload)  # type: ignore[arg-type]
        elif et == "PROJECT_UPDATED":
            await repo.apply_project_updated(envelope, payload)  # type: ignore[arg-type]
        elif et == "PROJECT_STATUS_CHANGED":
            await repo.apply_project_status_changed(envelope, payload)  # type: ignore[arg-type]
        elif et == "PROJECT_DELETED":
            await repo.apply_project_deleted(envelope, payload)  # type: ignore[arg-type]
        elif et == "ISSUE_CREATED":
            await repo.apply_issue_created(envelope, payload)  # type: ignore[arg-type]
        elif et == "ISSUE_UPDATED":
            await repo.apply_issue_updated(envelope, payload)  # type: ignore[arg-type]
        elif et == "ISSUE_STATUS_CHANGED":
            await repo.apply_issue_status_changed(envelope, payload)  # type: ignore[arg-type]
        elif et == "ISSUE_PRIORITY_CHANGED":
            await repo.apply_issue_priority_changed(envelope, payload)  # type: ignore[arg-type]
        elif et == "ISSUE_ASSIGNEE_CHANGED":
            await repo.apply_issue_assignee_changed(envelope, payload)  # type: ignore[arg-type]
        elif et == "ISSUE_DELETED":
            await repo.apply_issue_deleted(envelope, payload)  # type: ignore[arg-type]
        elif et == "SPRINT_CREATED":
            await repo.apply_sprint_created(envelope, payload)  # type: ignore[arg-type]
        elif et == "SPRINT_UPDATED":
            await repo.apply_sprint_updated(envelope, payload)  # type: ignore[arg-type]
        elif et == "SPRINT_STARTED":
            await repo.apply_sprint_started(envelope, payload)  # type: ignore[arg-type]
        elif et == "SPRINT_COMPLETED":
            await repo.apply_sprint_completed(envelope, payload)  # type: ignore[arg-type]
        elif et == "SPRINT_DELETED":
            await repo.apply_sprint_deleted(envelope, payload)  # type: ignore[arg-type]
        elif et == "SPRINT_ISSUE_ASSIGNED":
            await repo.apply_sprint_issue_assigned(envelope, payload)  # type: ignore[arg-type]
        elif et == "SPRINT_ISSUE_REMOVED":
            await repo.apply_sprint_issue_removed(envelope, payload)  # type: ignore[arg-type]
        elif et in (
            "DEFECT_CREATED",
            "DEFECT_UPDATED",
            "DEFECT_STATUS_CHANGED",
            "DEFECT_ASSIGNEE_CHANGED",
            "DEFECT_QA_OWNER_CHANGED",
            "DEFECT_DUPLICATED",
            "DEFECT_ARCHIVED",
            "DEFECT_RESTORED",
        ):
            await repo.apply_defect_event(envelope, payload)  # type: ignore[arg-type]
