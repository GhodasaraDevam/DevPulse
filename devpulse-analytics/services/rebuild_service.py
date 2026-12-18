from __future__ import annotations

import asyncio
from dataclasses import dataclass
import logging
import time
from datetime import date, datetime, timedelta, timezone
from typing import Any
from uuid import UUID, uuid4

from sqlalchemy import bindparam, delete, func, select, text
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession

from core.config import Settings
from core.metrics import AnalyticsMetrics
from db.models import (
    IssueProjection,
    ProcessedEvent,
    ProjectProjection,
    RebuildRun,
    SprintIssueProjection,
    SprintProjection,
    StagingIssueProjection,
    StagingProjectProjection,
    StagingSprintIssueProjection,
    StagingSprintProjection,
    StagingWorkspaceProjection,
    WorkspaceProjection,
    utcnow,
)
from db.session import DatabaseManager

logger = logging.getLogger(__name__)


class RebuildConflictError(Exception):
    """Raised when a rebuild cannot start because another rebuild is running or state is invalid."""


class RebuildNotFoundError(Exception):
    """Raised when a requested rebuild run does not exist."""


class RebuildTopologyError(Exception):
    """Raised when primary_database_url and database_url topology requirements are violated."""


class RebuildHandoffError(Exception):
    """Raised when snapshot handoff cannot verify outbox records safely."""


@dataclass(frozen=True)
class PgDatabaseIdentity:
    database_name: str
    database_oid: int
    server_addr: str | None
    server_port: int | None
    system_identifier: str | None

    def is_same_database(self, other: "PgDatabaseIdentity") -> bool:
        if self.database_name != other.database_name or self.database_oid != other.database_oid:
            return False
        if self.system_identifier is not None and other.system_identifier is not None:
            return self.system_identifier == other.system_identifier
        # Fallback when pg_control_system() is unavailable: require matching non-null host/port
        if self.server_addr != other.server_addr or self.server_port != other.server_port:
            return False
        return self.server_addr is not None and self.server_port is not None


def _ensure_utc(dt: datetime | str | None) -> datetime | None:
    if dt is None:
        return None
    if isinstance(dt, str):
        dt = datetime.fromisoformat(dt)
    if dt.tzinfo is None:
        return dt.replace(tzinfo=timezone.utc)
    return dt.astimezone(timezone.utc)


def _ensure_date(d: date | datetime | str | None) -> date | None:
    if d is None:
        return None
    if isinstance(d, datetime):
        return d.date()
    if isinstance(d, str):
        return date.fromisoformat(d[:10])
    return d


def _as_uuid(val: Any) -> UUID | None:
    if val is None:
        return None
    if isinstance(val, UUID):
        return val
    return UUID(str(val))


class AnalyticsRebuildService:
    """Rebuilds current-state analytics projections safely from authoritative primary domain tables.

    Consistency protocol:
    1. Opens a single PostgreSQL REPEATABLE READ READ ONLY snapshot transaction on the primary
       database across all 5 staging reads using keyset pagination (no OFFSET drift).
    2. Stages rows into isolated staging_* tables in bounded batches.
    3. Acquires cutover_lock + PostgreSQL pg_advisory_xact_lock (exclusive) before publication.
    4. Identifies any post-snapshot commits already processed into analytics.processed_events
       by checking visibility of their outbox_events.id inside the REPEATABLE READ snapshot.
       Any aggregate with an invisible (post-snapshot) outbox event or last_event_at > watermark
       is preserved untouched during cutover.
    5. Historical trend tables (issue_status_history, issue_assignee_history, sprint_issue_history)
       are preserved untouched.
    """

    def __init__(
        self,
        settings: Settings,
        db_manager: DatabaseManager,
        *,
        cutover_lock: asyncio.Lock | None = None,
        metrics: AnalyticsMetrics | None = None,
    ) -> None:
        self._settings = settings
        self._db_manager = db_manager
        self._cutover_lock = cutover_lock or asyncio.Lock()
        self._metrics = metrics or AnalyticsMetrics()

    def _tbl(self, name: str, is_postgres: bool) -> str:
        if is_postgres:
            return f'"{self._settings.primary_database_schema}".{name}'
        return name

    async def get_run(self, rebuild_id: UUID) -> RebuildRun:
        async with self._db_manager.session_factory() as session:
            run = await session.get(RebuildRun, rebuild_id)
            if run is None:
                raise RebuildNotFoundError(f"Rebuild run {rebuild_id} not found")
            return run

    async def list_runs(self, limit: int = 20) -> list[RebuildRun]:
        bounded = min(max(limit, 1), 100)
        async with self._db_manager.session_factory() as session:
            result = await session.scalars(
                select(RebuildRun).order_by(RebuildRun.started_at.desc()).limit(bounded)
            )
            return list(result)

    async def get_latest_run(self) -> RebuildRun | None:
        async with self._db_manager.session_factory() as session:
            return await session.scalar(
                select(RebuildRun).order_by(RebuildRun.started_at.desc()).limit(1)
            )

    async def start_rebuild(
        self,
        *,
        workspace_id: UUID | None = None,
        batch_size: int | None = None,
        triggered_by: str | None = None,
        before_cutover_hook: Any | None = None,
        after_snapshot_hook: Any | None = None,
        during_cutover_hook: Any | None = None,
    ) -> RebuildRun:
        await self._validate_same_database_topology()

        effective_batch = batch_size or self._settings.rebuild_default_batch_size
        run_id = uuid4()
        watermark = utcnow()

        async with self._db_manager.session_factory() as session:
            try:
                async with session.begin():
                    bind = session.get_bind()
                    if bind is not None and bind.dialect.name == "postgresql":
                        await session.execute(
                            text(
                                "SELECT pg_advisory_xact_lock(hashtext('devpulse_outbox_retention_rebuild'))"
                            )
                        )
                    existing_running = await session.scalar(
                        select(RebuildRun.id).where(RebuildRun.status == "RUNNING").limit(1)
                    )
                    if existing_running is not None:
                        raise RebuildConflictError("An analytics rebuild is already running")

                    run = RebuildRun(
                        id=run_id,
                        status="RUNNING",
                        workspace_id=workspace_id,
                        triggered_by=triggered_by,
                        batch_size=effective_batch,
                        watermark_at=watermark,
                        started_at=watermark,
                        updated_at=watermark,
                    )
                    session.add(run)
                    await session.flush()
            except IntegrityError as exc:
                raise RebuildConflictError("An analytics rebuild is already running") from exc

        return await self._execute_rebuild(
            run_id=run_id,
            workspace_id=workspace_id,
            batch_size=effective_batch,
            watermark=watermark,
            before_cutover_hook=before_cutover_hook,
            after_snapshot_hook=after_snapshot_hook,
            during_cutover_hook=during_cutover_hook,
        )

    async def retry_rebuild(
        self,
        rebuild_id: UUID,
        *,
        triggered_by: str | None = None,
    ) -> RebuildRun:
        async with self._db_manager.session_factory() as session:
            prior = await session.get(RebuildRun, rebuild_id)
            if prior is None:
                raise RebuildNotFoundError(f"Rebuild run {rebuild_id} not found")
            if prior.status != "FAILED":
                raise RebuildConflictError(
                    f"Only FAILED rebuild runs can be retried (current status: {prior.status})"
                )
            workspace_id = prior.workspace_id
            batch_size = prior.batch_size

        return await self.start_rebuild(
            workspace_id=workspace_id,
            batch_size=batch_size,
            triggered_by=triggered_by or prior.triggered_by,
        )

    async def _read_pg_database_identity(self, session: AsyncSession) -> PgDatabaseIdentity:
        row = (
            await session.execute(
                text(
                    "SELECT "
                    "current_database(), "
                    "(SELECT oid FROM pg_database WHERE datname = current_database()), "
                    "inet_server_addr()::text, "
                    "inet_server_port()"
                )
            )
        ).one()
        sys_id: str | None = None
        try:
            async with session.begin_nested():
                sys_val = await session.scalar(
                    text("SELECT system_identifier::text FROM pg_control_system()")
                )
                if sys_val is not None:
                    sys_id = str(sys_val)
        except Exception:
            sys_id = None
        return PgDatabaseIdentity(
            database_name=str(row[0]),
            database_oid=int(row[1]),
            server_addr=str(row[2]) if row[2] is not None else None,
            server_port=int(row[3]) if row[3] is not None else None,
            system_identifier=sys_id,
        )

    async def _validate_same_database_topology(self) -> None:
        """Ensure analytics and primary PostgreSQL engines resolve to the exact same database.

        PostgreSQL advisory locks (including devpulse_outbox_retention_rebuild) are database-scoped.
        If database_url and primary_database_url resolve to different PostgreSQL databases or
        clusters, retention and rebuild coordination locks would not coordinate.
        """
        if not self._db_manager._separate_primary_engine:
            return

        a_dialect = self._db_manager.engine.dialect.name
        p_dialect = self._db_manager.primary_engine.dialect.name
        if a_dialect != "postgresql" and p_dialect != "postgresql":
            return
        if a_dialect != "postgresql" or p_dialect != "postgresql":
            raise RebuildTopologyError(
                f"Unsupported database topology: analytics dialect ({a_dialect}) and primary "
                f"dialect ({p_dialect}) must both be PostgreSQL sharing the same database."
            )

        try:
            async with self._db_manager.session_factory() as a_sess:
                analytics_id = await self._read_pg_database_identity(a_sess)
            async with self._db_manager.primary_session_factory() as p_sess:
                primary_id = await self._read_pg_database_identity(p_sess)
        except Exception as exc:
            raise RebuildTopologyError(
                "Cannot verify same-database topology between analytics (database_url) and "
                f"primary (primary_database_url): {exc}. Ensure both point to the same reachable "
                "PostgreSQL database."
            ) from exc

        if not analytics_id.is_same_database(primary_id):
            raise RebuildTopologyError(
                "Unsupported separate-database topology: analytics (database_url) resolved to "
                f"database={analytics_id.database_name!r} (oid={analytics_id.database_oid}, "
                f"system_identifier={analytics_id.system_identifier}, "
                f"server={analytics_id.server_addr}:{analytics_id.server_port}), while primary "
                f"(primary_database_url) resolved to database={primary_id.database_name!r} "
                f"(oid={primary_id.database_oid}, system_identifier={primary_id.system_identifier}, "
                f"server={primary_id.server_addr}:{primary_id.server_port}). "
                "Configure primary_database_url and database_url to use the same PostgreSQL "
                "database so outbox retention and rebuild advisory locks coordinate safely."
            )

    async def _validate_primary_topology(self, p_session: AsyncSession, is_pg: bool) -> None:
        outbox_tbl = self._tbl("outbox_events", is_pg)
        if not is_pg:
            return
        try:
            async with p_session.begin_nested():
                await p_session.execute(text(f"SELECT 1 FROM {outbox_tbl} LIMIT 1"))
        except Exception as exc:
            raise RebuildTopologyError(
                f"Primary database topology validation failed: outbox_events ({outbox_tbl}) "
                f"is missing or unreachable: {exc}"
            ) from exc

    async def _fetch_aggregate_sequences(
        self,
        p_session: AsyncSession,
        is_pg: bool,
        aggregate_type: str,
        aggregate_ids: list[Any],
    ) -> dict[UUID, int]:
        if not aggregate_ids:
            return {}
        seq_tbl = self._tbl("outbox_aggregate_sequences", is_pg)
        id_params = list(aggregate_ids) if is_pg else [str(aid) for aid in aggregate_ids]
        try:
            async with p_session.begin_nested():
                rows = (
                    await p_session.execute(
                        text(
                            f"SELECT aggregate_id, last_sequence FROM {seq_tbl} "
                            f"WHERE aggregate_type = :agg_type AND aggregate_id IN :ids"
                        ).bindparams(bindparam("ids", expanding=True)),
                        {"agg_type": aggregate_type, "ids": id_params},
                    )
                ).all()
            result: dict[UUID, int] = {}
            for r in rows:
                uid = _as_uuid(r[0])
                if uid is not None and r[1] is not None:
                    result[uid] = int(r[1])
            return result
        except Exception:
            return {}

    async def _execute_rebuild(
        self,
        *,
        run_id: UUID,
        workspace_id: UUID | None,
        batch_size: int,
        watermark: datetime,
        before_cutover_hook: Any | None = None,
        after_snapshot_hook: Any | None = None,
        during_cutover_hook: Any | None = None,
    ) -> RebuildRun:
        started_monotonic = time.monotonic()
        snapshot_processed_seq: int | None = None
        try:
            async with self._db_manager.primary_session_factory() as p_session:
                is_pg = p_session.get_bind().dialect.name == "postgresql"
                if is_pg:
                    await p_session.connection(
                        execution_options={"isolation_level": "REPEATABLE READ"}
                    )
                    await p_session.execute(text("SET TRANSACTION READ ONLY"))

                # Coordinate brief exclusive cutover lock while establishing the primary REPEATABLE READ
                # snapshot and capturing the durable analytics processed_seq boundary (no wall-clock dependency).
                async with self._cutover_lock:
                    async with self._db_manager.session_factory() as a_session:
                        async with a_session.begin():
                            bind = a_session.get_bind()
                            if bind is not None and bind.dialect.name == "postgresql":
                                await a_session.execute(
                                    text("SELECT pg_advisory_xact_lock(hashtext('devpulse_analytics_cutover'))")
                                )
                            await p_session.execute(text("SELECT 1"))
                            await self._validate_primary_topology(p_session, is_pg)
                            max_seq = await a_session.scalar(
                                select(func.coalesce(func.max(ProcessedEvent.processed_seq), 0))
                            )
                            snapshot_processed_seq = int(max_seq or 0)
                            run = await a_session.get(RebuildRun, run_id)
                            if run is not None:
                                run.snapshot_processed_seq = snapshot_processed_seq
                                run.updated_at = utcnow()

                if after_snapshot_hook is not None:
                    hook_res = after_snapshot_hook(run_id, watermark)
                    if asyncio.iscoroutine(hook_res):
                        await hook_res

                await self._stage_workspaces(p_session, is_pg, run_id, workspace_id, batch_size, watermark)
                await self._stage_projects(p_session, is_pg, run_id, workspace_id, batch_size, watermark)
                await self._stage_issues(p_session, is_pg, run_id, workspace_id, batch_size, watermark)
                await self._stage_sprints(p_session, is_pg, run_id, workspace_id, batch_size, watermark)
                await self._stage_sprint_issues(p_session, is_pg, run_id, workspace_id, batch_size, watermark)

                if before_cutover_hook is not None:
                    hook_result = before_cutover_hook(run_id, watermark)
                    if asyncio.iscoroutine(hook_result):
                        await hook_result

                await self._publish_staging_atomically(
                    p_session,
                    is_pg,
                    run_id,
                    workspace_id,
                    watermark,
                    snapshot_processed_seq=snapshot_processed_seq,
                    during_cutover_hook=during_cutover_hook,
                )

            self._metrics.record_rebuild("completed", time.monotonic() - started_monotonic)
            return await self.get_run(run_id)

        except Exception as exc:
            error_msg = str(exc)[:2000]
            logger.error(
                "Analytics rebuild failed",
                extra={"rebuild_id": str(run_id), "error": error_msg},
            )
            async with self._db_manager.session_factory() as session:
                async with session.begin():
                    run = await session.get(RebuildRun, run_id)
                    if run is not None and run.status == "RUNNING":
                        run.status = "FAILED"
                        run.last_error = error_msg
                        run.updated_at = utcnow()
                    await self._delete_staging_rows(session, run_id)
            self._metrics.record_rebuild("failed", time.monotonic() - started_monotonic)
            raise

    async def _stage_workspaces(
        self,
        p_session: AsyncSession,
        is_pg: bool,
        run_id: UUID,
        workspace_id: UUID | None,
        batch_size: int,
        watermark: datetime,
    ) -> None:
        last_id: Any = None
        total = 0
        ws_tbl = self._tbl("workspaces", is_pg)
        while True:
            clauses: list[str] = []
            params: dict[str, Any] = {"limit": batch_size}
            if workspace_id is not None:
                clauses.append("id = :ws_id")
                params["ws_id"] = str(workspace_id) if not is_pg else workspace_id
            if last_id is not None:
                clauses.append("id > :last_id")
                params["last_id"] = last_id
            where_sql = f"WHERE {' AND '.join(clauses)}" if clauses else ""

            rows = (
                await p_session.execute(
                    text(
                        f"SELECT id, name, slug, created_at, updated_at FROM {ws_tbl} "
                        f"{where_sql} ORDER BY id ASC LIMIT :limit"
                    ),
                    params,
                )
            ).mappings().all()

            if not rows:
                break

            ws_ids = [r["id"] for r in rows]
            seq_map = await self._fetch_aggregate_sequences(p_session, is_pg, "WORKSPACE", ws_ids)

            async with self._db_manager.session_factory() as a_session:
                async with a_session.begin():
                    for r in rows:
                        ws_uuid = _as_uuid(r["id"])
                        last_at = _ensure_utc(r["updated_at"]) or _ensure_utc(r["created_at"]) or watermark
                        a_session.add(
                            StagingWorkspaceProjection(
                                rebuild_run_id=run_id,
                                workspace_id=ws_uuid,  # type: ignore[arg-type]
                                name=r["name"],
                                slug=r["slug"],
                                is_deleted=False,
                                deleted_at=None,
                                last_event_at=last_at,
                                last_event_sequence=seq_map.get(ws_uuid) if ws_uuid else None,
                            )
                        )
                    total += len(rows)
                    run = await a_session.get(RebuildRun, run_id)
                    if run is not None:
                        run.workspaces_processed = total
                        run.updated_at = utcnow()

            last_id = rows[-1]["id"]
            if len(rows) < batch_size:
                break

    async def _stage_projects(
        self,
        p_session: AsyncSession,
        is_pg: bool,
        run_id: UUID,
        workspace_id: UUID | None,
        batch_size: int,
        watermark: datetime,
    ) -> None:
        last_id: Any = None
        total = 0
        proj_tbl = self._tbl("projects", is_pg)
        while True:
            clauses: list[str] = []
            params: dict[str, Any] = {"limit": batch_size}
            if workspace_id is not None:
                clauses.append("workspace_id = :ws_id")
                params["ws_id"] = str(workspace_id) if not is_pg else workspace_id
            if last_id is not None:
                clauses.append("id > :last_id")
                params["last_id"] = last_id
            where_sql = f"WHERE {' AND '.join(clauses)}" if clauses else ""

            rows = (
                await p_session.execute(
                    text(
                        f"SELECT id, workspace_id, name, project_key, status, created_at, updated_at "
                        f"FROM {proj_tbl} {where_sql} ORDER BY id ASC LIMIT :limit"
                    ),
                    params,
                )
            ).mappings().all()

            if not rows:
                break

            proj_ids = [r["id"] for r in rows]
            seq_map = await self._fetch_aggregate_sequences(p_session, is_pg, "PROJECT", proj_ids)

            async with self._db_manager.session_factory() as a_session:
                async with a_session.begin():
                    for r in rows:
                        pid = _as_uuid(r["id"])
                        last_at = _ensure_utc(r["updated_at"]) or _ensure_utc(r["created_at"]) or watermark
                        a_session.add(
                            StagingProjectProjection(
                                rebuild_run_id=run_id,
                                project_id=pid,  # type: ignore[arg-type]
                                workspace_id=_as_uuid(r["workspace_id"]),  # type: ignore[arg-type]
                                name=r["name"],
                                project_key=r["project_key"],
                                status=r["status"],
                                is_deleted=False,
                                deleted_at=None,
                                last_event_at=last_at,
                                last_event_sequence=seq_map.get(pid) if pid else None,
                            )
                        )
                    total += len(rows)
                    run = await a_session.get(RebuildRun, run_id)
                    if run is not None:
                        run.projects_processed = total
                        run.updated_at = utcnow()

            last_id = rows[-1]["id"]
            if len(rows) < batch_size:
                break

    async def _stage_issues(
        self,
        p_session: AsyncSession,
        is_pg: bool,
        run_id: UUID,
        workspace_id: UUID | None,
        batch_size: int,
        watermark: datetime,
    ) -> None:
        last_id: Any = None
        total = 0
        issues_tbl = self._tbl("issues", is_pg)
        proj_tbl = self._tbl("projects", is_pg)
        act_tbl = self._tbl("issue_activities", is_pg)
        while True:
            clauses: list[str] = []
            params: dict[str, Any] = {"limit": batch_size}
            if workspace_id is not None:
                clauses.append("p.workspace_id = :ws_id")
                params["ws_id"] = str(workspace_id) if not is_pg else workspace_id
            if last_id is not None:
                clauses.append("i.id > :last_id")
                params["last_id"] = last_id
            where_sql = f"WHERE {' AND '.join(clauses)}" if clauses else ""

            rows = (
                await p_session.execute(
                    text(
                        f"SELECT i.id, p.workspace_id, i.project_id, i.issue_key, i.title, "
                        f"i.issue_type, i.status, i.priority, i.reporter_id, i.assignee_id, "
                        f"i.created_at, i.updated_at "
                        f"FROM {issues_tbl} i JOIN {proj_tbl} p ON p.id = i.project_id "
                        f"{where_sql} ORDER BY i.id ASC LIMIT :limit"
                    ),
                    params,
                )
            ).mappings().all()

            if not rows:
                break

            issue_ids = [r["id"] for r in rows]
            seq_map = await self._fetch_aggregate_sequences(p_session, is_pg, "ISSUE", issue_ids)
            activity_map: dict[tuple[UUID, str], datetime] = {}
            try:
                async with p_session.begin_nested():
                    act_rows = (
                        await p_session.execute(
                            text(
                                f"SELECT issue_id, activity_type, MAX(created_at) AS max_at "
                                f"FROM {act_tbl} WHERE issue_id IN :ids "
                                f"AND activity_type IN ('STATUS_CHANGED', 'PRIORITY_CHANGED', 'ASSIGNEE_CHANGED') "
                                f"GROUP BY issue_id, activity_type"
                            ).bindparams(bindparam("ids", expanding=True)),
                            {"ids": list(issue_ids)},
                        )
                    ).mappings().all()
                for ar in act_rows:
                    uid = _as_uuid(ar["issue_id"])
                    dt = _ensure_utc(ar["max_at"])
                    if uid is not None and dt is not None:
                        activity_map[(uid, str(ar["activity_type"]))] = min(dt, watermark)
            except Exception:
                pass

            async with self._db_manager.session_factory() as a_session:
                async with a_session.begin():
                    for r in rows:
                        iid = _as_uuid(r["id"])
                        created_at = _ensure_utc(r["created_at"]) or watermark
                        updated_at = _ensure_utc(r["updated_at"]) or created_at
                        seq_val = seq_map.get(iid) if iid else None
                        a_session.add(
                            StagingIssueProjection(
                                rebuild_run_id=run_id,
                                issue_id=iid,  # type: ignore[arg-type]
                                workspace_id=_as_uuid(r["workspace_id"]),  # type: ignore[arg-type]
                                project_id=_as_uuid(r["project_id"]),  # type: ignore[arg-type]
                                issue_key=r["issue_key"],
                                title=r["title"],
                                issue_type=r["issue_type"],
                                status=r["status"],
                                priority=r["priority"],
                                reporter_id=_as_uuid(r["reporter_id"]),
                                assignee_id=_as_uuid(r["assignee_id"]),
                                created_at=created_at,
                                status_updated_at=activity_map.get((iid, "STATUS_CHANGED"), created_at),  # type: ignore[arg-type]
                                priority_updated_at=activity_map.get((iid, "PRIORITY_CHANGED"), created_at),  # type: ignore[arg-type]
                                assignee_updated_at=activity_map.get((iid, "ASSIGNEE_CHANGED"), created_at),  # type: ignore[arg-type]
                                last_event_at=updated_at,
                                last_event_sequence=seq_val,
                                status_updated_sequence=seq_val,
                                priority_updated_sequence=seq_val,
                                assignee_updated_sequence=seq_val,
                                is_deleted=False,
                                deleted_at=None,
                            )
                        )
                    total += len(rows)
                    run = await a_session.get(RebuildRun, run_id)
                    if run is not None:
                        run.issues_processed = total
                        run.updated_at = utcnow()

            last_id = rows[-1]["id"]
            if len(rows) < batch_size:
                break

    async def _stage_sprints(
        self,
        p_session: AsyncSession,
        is_pg: bool,
        run_id: UUID,
        workspace_id: UUID | None,
        batch_size: int,
        watermark: datetime,
    ) -> None:
        last_id: Any = None
        total = 0
        sprints_tbl = self._tbl("sprints", is_pg)
        proj_tbl = self._tbl("projects", is_pg)
        while True:
            clauses: list[str] = []
            params: dict[str, Any] = {"limit": batch_size}
            if workspace_id is not None:
                clauses.append("p.workspace_id = :ws_id")
                params["ws_id"] = str(workspace_id) if not is_pg else workspace_id
            if last_id is not None:
                clauses.append("s.id > :last_id")
                params["last_id"] = last_id
            where_sql = f"WHERE {' AND '.join(clauses)}" if clauses else ""

            rows = (
                await p_session.execute(
                    text(
                        f"SELECT s.id, p.workspace_id, s.project_id, s.name, s.status, "
                        f"s.start_date, s.end_date, s.created_at, s.updated_at "
                        f"FROM {sprints_tbl} s JOIN {proj_tbl} p ON p.id = s.project_id "
                        f"{where_sql} ORDER BY s.id ASC LIMIT :limit"
                    ),
                    params,
                )
            ).mappings().all()

            if not rows:
                break

            sprint_ids = [r["id"] for r in rows]
            seq_map = await self._fetch_aggregate_sequences(p_session, is_pg, "SPRINT", sprint_ids)

            async with self._db_manager.session_factory() as a_session:
                async with a_session.begin():
                    for r in rows:
                        sid = _as_uuid(r["id"])
                        updated_at = _ensure_utc(r["updated_at"]) or _ensure_utc(r["created_at"]) or watermark
                        status_val = r["status"]
                        started_at = updated_at if status_val in ("ACTIVE", "COMPLETED") else None
                        completed_at = updated_at if status_val == "COMPLETED" else None
                        a_session.add(
                            StagingSprintProjection(
                                rebuild_run_id=run_id,
                                sprint_id=sid,  # type: ignore[arg-type]
                                workspace_id=_as_uuid(r["workspace_id"]),  # type: ignore[arg-type]
                                project_id=_as_uuid(r["project_id"]),  # type: ignore[arg-type]
                                name=r["name"],
                                status=status_val,
                                start_date=_ensure_date(r["start_date"]),
                                end_date=_ensure_date(r["end_date"]),
                                started_at=started_at,
                                completed_at=completed_at,
                                is_deleted=False,
                                deleted_at=None,
                                last_event_at=updated_at,
                                last_event_sequence=seq_map.get(sid) if sid else None,
                            )
                        )
                    total += len(rows)
                    run = await a_session.get(RebuildRun, run_id)
                    if run is not None:
                        run.sprints_processed = total
                        run.updated_at = utcnow()

            last_id = rows[-1]["id"]
            if len(rows) < batch_size:
                break

    async def _stage_sprint_issues(
        self,
        p_session: AsyncSession,
        is_pg: bool,
        run_id: UUID,
        workspace_id: UUID | None,
        batch_size: int,
        watermark: datetime,
    ) -> None:
        last_sprint_id: Any = None
        last_issue_id: Any = None
        total = 0
        si_tbl = self._tbl("sprint_issues", is_pg)
        s_tbl = self._tbl("sprints", is_pg)
        p_tbl = self._tbl("projects", is_pg)
        while True:
            clauses: list[str] = []
            params: dict[str, Any] = {"limit": batch_size}
            if workspace_id is not None:
                clauses.append("p.workspace_id = :ws_id")
                params["ws_id"] = str(workspace_id) if not is_pg else workspace_id
            if last_sprint_id is not None:
                clauses.append(
                    "(si.sprint_id > :last_sid OR (si.sprint_id = :last_sid AND si.issue_id > :last_iid))"
                )
                params["last_sid"] = last_sprint_id
                params["last_iid"] = last_issue_id
            where_sql = f"WHERE {' AND '.join(clauses)}" if clauses else ""

            rows = (
                await p_session.execute(
                    text(
                        f"SELECT si.sprint_id, si.issue_id, p.workspace_id, s.project_id, si.added_at "
                        f"FROM {si_tbl} si "
                        f"JOIN {s_tbl} s ON s.id = si.sprint_id "
                        f"JOIN {p_tbl} p ON p.id = s.project_id "
                        f"{where_sql} ORDER BY si.sprint_id ASC, si.issue_id ASC LIMIT :limit"
                    ),
                    params,
                )
            ).mappings().all()

            if not rows:
                break

            sprint_ids = list({r["sprint_id"] for r in rows})
            seq_map = await self._fetch_aggregate_sequences(p_session, is_pg, "SPRINT", sprint_ids)

            async with self._db_manager.session_factory() as a_session:
                async with a_session.begin():
                    for r in rows:
                        sid = _as_uuid(r["sprint_id"])
                        added_at = _ensure_utc(r["added_at"]) or watermark
                        a_session.add(
                            StagingSprintIssueProjection(
                                rebuild_run_id=run_id,
                                sprint_id=sid,  # type: ignore[arg-type]
                                issue_id=_as_uuid(r["issue_id"]),  # type: ignore[arg-type]
                                workspace_id=_as_uuid(r["workspace_id"]),  # type: ignore[arg-type]
                                project_id=_as_uuid(r["project_id"]),  # type: ignore[arg-type]
                                assigned_at=added_at,
                                removed_at=None,
                                is_active=True,
                                last_event_at=added_at,
                                last_event_sequence=seq_map.get(sid) if sid else None,
                            )
                        )
                    total += len(rows)
                    run = await a_session.get(RebuildRun, run_id)
                    if run is not None:
                        run.sprint_issues_processed = total
                        run.updated_at = utcnow()

            last_sprint_id = rows[-1]["sprint_id"]
            last_issue_id = rows[-1]["issue_id"]
            if len(rows) < batch_size:
                break

    async def _collect_post_snapshot_aggregates(
        self,
        p_session: AsyncSession,
        is_pg: bool,
        a_session: AsyncSession,
        watermark: datetime,
        snapshot_processed_seq: int | None = None,
    ) -> tuple[set[UUID], bool]:
        """Identify aggregates whose events were processed after snapshot start and were NOT
        visible in the REPEATABLE READ snapshot (e.g. in-flight transactions committed post-snapshot).

        Uses the durable analytics.processed_events.processed_seq boundary rather than wall-clock
        timestamps, and verifies that any event invisible in the snapshot still exists in primary
        outbox_events so purged outbox rows never masquerade as post-snapshot commits.
        Returns (post_snapshot_aggregate_ids, used_durable_handoff).
        """
        if snapshot_processed_seq is not None:
            recent_events = list(
                await a_session.scalars(
                    select(ProcessedEvent).where(
                        ProcessedEvent.processed_seq > snapshot_processed_seq
                    )
                )
            )
        else:
            recent_events = list(
                await a_session.scalars(
                    select(ProcessedEvent).where(ProcessedEvent.processed_at >= watermark)
                )
            )
        if not recent_events:
            return set(), True

        event_ids = [ev.event_id for ev in recent_events]
        outbox_tbl = self._tbl("outbox_events", is_pg)
        visible_in_snapshot: set[UUID] = set()
        try:
            id_params = list(event_ids) if is_pg else [str(eid) for eid in event_ids]
            async with p_session.begin_nested():
                rows = (
                    await p_session.execute(
                        text(f"SELECT id FROM {outbox_tbl} WHERE id IN :ids").bindparams(
                            bindparam("ids", expanding=True)
                        ),
                        {"ids": id_params},
                    )
                ).all()
            visible_in_snapshot = {_as_uuid(r[0]) for r in rows if _as_uuid(r[0]) is not None}
        except Exception as exc:
            if is_pg:
                raise RebuildHandoffError(
                    f"Cannot verify snapshot handoff against {outbox_tbl}: {exc}"
                ) from exc
            # Minimal SQLite test schemas without outbox_events fall back to occurred_at > watermark
            return (
                {
                    ev.aggregate_id
                    for ev in recent_events
                    if (_ensure_utc(ev.occurred_at) or watermark) > watermark
                },
                False,
            )

        missing_from_snapshot = [
            ev for ev in recent_events if ev.event_id not in visible_in_snapshot
        ]
        if not missing_from_snapshot:
            return set(), True

        missing_ids = [ev.event_id for ev in missing_from_snapshot]
        missing_params = list(missing_ids) if is_pg else [str(eid) for eid in missing_ids]
        try:
            async with self._db_manager.primary_session_factory() as current_p_session:
                current_rows = (
                    await current_p_session.execute(
                        text(f"SELECT id FROM {outbox_tbl} WHERE id IN :ids").bindparams(
                            bindparam("ids", expanding=True)
                        ),
                        {"ids": missing_params},
                    )
                ).all()
            present_in_current = {_as_uuid(r[0]) for r in current_rows if _as_uuid(r[0]) is not None}
        except Exception as exc:
            raise RebuildHandoffError(
                f"Cannot verify post-snapshot outbox visibility on primary database: {exc}"
            ) from exc

        purged_or_missing = [
            str(ev.event_id) for ev in missing_from_snapshot if ev.event_id not in present_in_current
        ]
        if purged_or_missing:
            raise RebuildHandoffError(
                "Cannot complete snapshot handoff: required outbox_events record(s) missing or "
                f"purged before examination ({len(purged_or_missing)} missing, e.g. {purged_or_missing[0]})"
            )

        return {ev.aggregate_id for ev in missing_from_snapshot}, True

    async def _publish_staging_atomically(
        self,
        p_session: AsyncSession,
        is_pg: bool,
        run_id: UUID,
        workspace_id: UUID | None,
        watermark: datetime,
        *,
        snapshot_processed_seq: int | None = None,
        during_cutover_hook: Any | None = None,
    ) -> None:
        async with self._cutover_lock:
            async with self._db_manager.session_factory() as session:
                async with session.begin():
                    bind = session.get_bind()
                    if bind is not None and bind.dialect.name == "postgresql":
                        await session.execute(
                            text("SELECT pg_advisory_xact_lock(hashtext('devpulse_analytics_cutover'))")
                        )

                    if during_cutover_hook is not None:
                        hook_res = during_cutover_hook(run_id, watermark)
                        if asyncio.iscoroutine(hook_res):
                            await hook_res

                    post_snapshot_aggregates, used_durable_handoff = (
                        await self._collect_post_snapshot_aggregates(
                            p_session, is_pg, session, watermark, snapshot_processed_seq
                        )
                    )

                    await self._cutover_workspaces(
                        session, run_id, workspace_id, watermark, post_snapshot_aggregates, used_durable_handoff
                    )
                    await self._cutover_projects(
                        session, run_id, workspace_id, watermark, post_snapshot_aggregates, used_durable_handoff
                    )
                    await self._cutover_issues(
                        session, run_id, workspace_id, watermark, post_snapshot_aggregates, used_durable_handoff
                    )
                    await self._cutover_sprints(
                        session, run_id, workspace_id, watermark, post_snapshot_aggregates, used_durable_handoff
                    )
                    await self._cutover_sprint_issues(
                        session, run_id, workspace_id, watermark, post_snapshot_aggregates, used_durable_handoff
                    )

                    await self._delete_staging_rows(session, run_id)
                    run = await session.get(RebuildRun, run_id)
                    if run is not None:
                        run.status = "COMPLETED"
                        run.completed_at = utcnow()
                        run.updated_at = utcnow()

    def _is_preserved_post_snapshot(
        self,
        entity_id: UUID,
        last_event_at: datetime | None,
        watermark: datetime,
        post_snapshot_aggregates: set[UUID],
        *,
        existing_seq: int | None = None,
        staged_seq: int | None = None,
        used_durable_handoff: bool = True,
    ) -> bool:
        if entity_id in post_snapshot_aggregates:
            return True
        if existing_seq is not None and staged_seq is not None and existing_seq > staged_seq:
            return True
        if not used_durable_handoff:
            dt = _ensure_utc(last_event_at)
            return dt is not None and dt > watermark
        return False

    async def _cutover_workspaces(
        self,
        session: AsyncSession,
        run_id: UUID,
        workspace_id: UUID | None,
        watermark: datetime,
        post_snapshot_aggregates: set[UUID],
        used_durable_handoff: bool = True,
    ) -> None:
        staged = list(
            await session.scalars(
                select(StagingWorkspaceProjection).where(
                    StagingWorkspaceProjection.rebuild_run_id == run_id
                )
            )
        )
        staged_ids = {s.workspace_id for s in staged}
        for s in staged:
            existing = await session.get(WorkspaceProjection, s.workspace_id)
            if existing is None:
                session.add(
                    WorkspaceProjection(
                        workspace_id=s.workspace_id,
                        name=s.name,
                        slug=s.slug,
                        is_deleted=False,
                        deleted_at=None,
                        last_event_at=s.last_event_at,
                        last_event_sequence=s.last_event_sequence,
                    )
                )
            elif not self._is_preserved_post_snapshot(
                s.workspace_id,
                existing.last_event_at,
                watermark,
                post_snapshot_aggregates,
                existing_seq=existing.last_event_sequence,
                staged_seq=s.last_event_sequence,
                used_durable_handoff=used_durable_handoff,
            ):
                existing.name = s.name
                existing.slug = s.slug
                existing.is_deleted = False
                existing.deleted_at = None
                existing.last_event_at = s.last_event_at
                if s.last_event_sequence is not None:
                    existing.last_event_sequence = s.last_event_sequence

        stmt = select(WorkspaceProjection).where(WorkspaceProjection.is_deleted.is_(False))
        if workspace_id is not None:
            stmt = stmt.where(WorkspaceProjection.workspace_id == workspace_id)
        for row in await session.scalars(stmt):
            if row.workspace_id not in staged_ids and not self._is_preserved_post_snapshot(
                row.workspace_id,
                row.last_event_at,
                watermark,
                post_snapshot_aggregates,
                used_durable_handoff=used_durable_handoff,
            ):
                row.is_deleted = True
                row.deleted_at = watermark
                row.last_event_at = watermark

    async def _cutover_projects(
        self,
        session: AsyncSession,
        run_id: UUID,
        workspace_id: UUID | None,
        watermark: datetime,
        post_snapshot_aggregates: set[UUID],
        used_durable_handoff: bool = True,
    ) -> None:
        staged = list(
            await session.scalars(
                select(StagingProjectProjection).where(
                    StagingProjectProjection.rebuild_run_id == run_id
                )
            )
        )
        staged_ids = {s.project_id for s in staged}
        for s in staged:
            existing = await session.get(ProjectProjection, s.project_id)
            if existing is None:
                session.add(
                    ProjectProjection(
                        project_id=s.project_id,
                        workspace_id=s.workspace_id,
                        name=s.name,
                        project_key=s.project_key,
                        status=s.status,
                        is_deleted=False,
                        deleted_at=None,
                        last_event_at=s.last_event_at,
                        last_event_sequence=s.last_event_sequence,
                    )
                )
            elif not self._is_preserved_post_snapshot(
                s.project_id,
                existing.last_event_at,
                watermark,
                post_snapshot_aggregates,
                existing_seq=existing.last_event_sequence,
                staged_seq=s.last_event_sequence,
                used_durable_handoff=used_durable_handoff,
            ):
                existing.workspace_id = s.workspace_id
                existing.name = s.name
                existing.project_key = s.project_key
                existing.status = s.status
                existing.is_deleted = False
                existing.deleted_at = None
                existing.last_event_at = s.last_event_at
                if s.last_event_sequence is not None:
                    existing.last_event_sequence = s.last_event_sequence

        stmt = select(ProjectProjection).where(ProjectProjection.is_deleted.is_(False))
        if workspace_id is not None:
            stmt = stmt.where(ProjectProjection.workspace_id == workspace_id)
        for row in await session.scalars(stmt):
            if row.project_id not in staged_ids and not self._is_preserved_post_snapshot(
                row.project_id,
                row.last_event_at,
                watermark,
                post_snapshot_aggregates,
                used_durable_handoff=used_durable_handoff,
            ):
                row.is_deleted = True
                row.deleted_at = watermark
                row.last_event_at = watermark

    async def _cutover_issues(
        self,
        session: AsyncSession,
        run_id: UUID,
        workspace_id: UUID | None,
        watermark: datetime,
        post_snapshot_aggregates: set[UUID],
        used_durable_handoff: bool = True,
    ) -> None:
        staged = list(
            await session.scalars(
                select(StagingIssueProjection).where(
                    StagingIssueProjection.rebuild_run_id == run_id
                )
            )
        )
        staged_ids = {s.issue_id for s in staged}
        for s in staged:
            existing = await session.get(IssueProjection, s.issue_id)
            if existing is None:
                session.add(
                    IssueProjection(
                        issue_id=s.issue_id,
                        workspace_id=s.workspace_id,
                        project_id=s.project_id,
                        issue_key=s.issue_key,
                        title=s.title,
                        issue_type=s.issue_type,
                        status=s.status,
                        priority=s.priority,
                        reporter_id=s.reporter_id,
                        assignee_id=s.assignee_id,
                        created_at=s.created_at,
                        status_updated_at=s.status_updated_at,
                        priority_updated_at=s.priority_updated_at,
                        assignee_updated_at=s.assignee_updated_at,
                        last_event_at=s.last_event_at,
                        last_event_sequence=s.last_event_sequence,
                        status_updated_sequence=s.status_updated_sequence,
                        priority_updated_sequence=s.priority_updated_sequence,
                        assignee_updated_sequence=s.assignee_updated_sequence,
                        is_deleted=False,
                        deleted_at=None,
                    )
                )
            elif not self._is_preserved_post_snapshot(
                s.issue_id,
                existing.last_event_at,
                watermark,
                post_snapshot_aggregates,
                existing_seq=existing.last_event_sequence,
                staged_seq=s.last_event_sequence,
                used_durable_handoff=used_durable_handoff,
            ):
                existing.workspace_id = s.workspace_id
                existing.project_id = s.project_id
                existing.issue_key = s.issue_key
                existing.title = s.title
                existing.issue_type = s.issue_type
                existing.status = s.status
                existing.priority = s.priority
                existing.reporter_id = s.reporter_id
                existing.assignee_id = s.assignee_id
                existing.created_at = s.created_at
                existing.status_updated_at = s.status_updated_at
                existing.priority_updated_at = s.priority_updated_at
                existing.assignee_updated_at = s.assignee_updated_at
                existing.last_event_at = s.last_event_at
                if s.last_event_sequence is not None:
                    existing.last_event_sequence = s.last_event_sequence
                    existing.status_updated_sequence = s.status_updated_sequence
                    existing.priority_updated_sequence = s.priority_updated_sequence
                    existing.assignee_updated_sequence = s.assignee_updated_sequence
                existing.is_deleted = False
                existing.deleted_at = None

        stmt = select(IssueProjection).where(IssueProjection.is_deleted.is_(False))
        if workspace_id is not None:
            stmt = stmt.where(IssueProjection.workspace_id == workspace_id)
        for row in await session.scalars(stmt):
            if row.issue_id not in staged_ids and not self._is_preserved_post_snapshot(
                row.issue_id,
                row.last_event_at,
                watermark,
                post_snapshot_aggregates,
                used_durable_handoff=used_durable_handoff,
            ):
                row.is_deleted = True
                row.deleted_at = watermark
                row.last_event_at = watermark

    async def _cutover_sprints(
        self,
        session: AsyncSession,
        run_id: UUID,
        workspace_id: UUID | None,
        watermark: datetime,
        post_snapshot_aggregates: set[UUID],
        used_durable_handoff: bool = True,
    ) -> None:
        staged = list(
            await session.scalars(
                select(StagingSprintProjection).where(
                    StagingSprintProjection.rebuild_run_id == run_id
                )
            )
        )
        staged_ids = {s.sprint_id for s in staged}
        for s in staged:
            existing = await session.get(SprintProjection, s.sprint_id)
            if existing is None:
                session.add(
                    SprintProjection(
                        sprint_id=s.sprint_id,
                        workspace_id=s.workspace_id,
                        project_id=s.project_id,
                        name=s.name,
                        status=s.status,
                        start_date=s.start_date,
                        end_date=s.end_date,
                        started_at=s.started_at,
                        completed_at=s.completed_at,
                        is_deleted=False,
                        deleted_at=None,
                        last_event_at=s.last_event_at,
                        last_event_sequence=s.last_event_sequence,
                    )
                )
            elif not self._is_preserved_post_snapshot(
                s.sprint_id,
                existing.last_event_at,
                watermark,
                post_snapshot_aggregates,
                existing_seq=existing.last_event_sequence,
                staged_seq=s.last_event_sequence,
                used_durable_handoff=used_durable_handoff,
            ):
                existing.workspace_id = s.workspace_id
                existing.project_id = s.project_id
                existing.name = s.name
                existing.status = s.status
                existing.start_date = s.start_date
                existing.end_date = s.end_date
                existing.started_at = existing.started_at or s.started_at
                existing.completed_at = existing.completed_at or s.completed_at
                existing.is_deleted = False
                existing.deleted_at = None
                existing.last_event_at = s.last_event_at
                if s.last_event_sequence is not None:
                    existing.last_event_sequence = s.last_event_sequence

        stmt = select(SprintProjection).where(SprintProjection.is_deleted.is_(False))
        if workspace_id is not None:
            stmt = stmt.where(SprintProjection.workspace_id == workspace_id)
        for row in await session.scalars(stmt):
            if row.sprint_id not in staged_ids and not self._is_preserved_post_snapshot(
                row.sprint_id,
                row.last_event_at,
                watermark,
                post_snapshot_aggregates,
                used_durable_handoff=used_durable_handoff,
            ):
                row.is_deleted = True
                row.deleted_at = watermark
                row.last_event_at = watermark

    async def _cutover_sprint_issues(
        self,
        session: AsyncSession,
        run_id: UUID,
        workspace_id: UUID | None,
        watermark: datetime,
        post_snapshot_aggregates: set[UUID],
        used_durable_handoff: bool = True,
    ) -> None:
        staged = list(
            await session.scalars(
                select(StagingSprintIssueProjection).where(
                    StagingSprintIssueProjection.rebuild_run_id == run_id
                )
            )
        )
        staged_keys = {(s.sprint_id, s.issue_id) for s in staged}
        for s in staged:
            existing = await session.get(SprintIssueProjection, (s.sprint_id, s.issue_id))
            preserved = (
                s.sprint_id in post_snapshot_aggregates
                or s.issue_id in post_snapshot_aggregates
                or (
                    existing is not None
                    and existing.last_event_sequence is not None
                    and s.last_event_sequence is not None
                    and existing.last_event_sequence > s.last_event_sequence
                )
                or (
                    not used_durable_handoff
                    and existing is not None
                    and (_ensure_utc(existing.last_event_at) > watermark)
                )
            )
            if existing is None:
                session.add(
                    SprintIssueProjection(
                        sprint_id=s.sprint_id,
                        issue_id=s.issue_id,
                        workspace_id=s.workspace_id,
                        project_id=s.project_id,
                        assigned_at=s.assigned_at,
                        removed_at=None,
                        is_active=True,
                        last_event_at=s.last_event_at,
                        last_event_sequence=s.last_event_sequence,
                    )
                )
            elif not preserved:
                existing.workspace_id = s.workspace_id
                existing.project_id = s.project_id
                existing.assigned_at = s.assigned_at
                existing.removed_at = None
                existing.is_active = True
                existing.last_event_at = s.last_event_at
                if s.last_event_sequence is not None:
                    existing.last_event_sequence = s.last_event_sequence

        stmt = select(SprintIssueProjection).where(SprintIssueProjection.is_active.is_(True))
        if workspace_id is not None:
            stmt = stmt.where(SprintIssueProjection.workspace_id == workspace_id)
        for row in await session.scalars(stmt):
            preserved = (
                row.sprint_id in post_snapshot_aggregates
                or row.issue_id in post_snapshot_aggregates
                or (not used_durable_handoff and (_ensure_utc(row.last_event_at) > watermark))
            )
            if (row.sprint_id, row.issue_id) not in staged_keys and not preserved:
                row.is_active = False
                row.removed_at = watermark
                row.last_event_at = watermark

    async def _delete_staging_rows(self, session: AsyncSession, run_id: UUID) -> None:
        for model in (
            StagingSprintIssueProjection,
            StagingSprintProjection,
            StagingIssueProjection,
            StagingProjectProjection,
            StagingWorkspaceProjection,
        ):
            await session.execute(delete(model).where(model.rebuild_run_id == run_id))
