from __future__ import annotations

import logging
from collections import Counter, defaultdict
from dataclasses import asdict, dataclass
from typing import Any
from uuid import UUID, uuid4

from sqlalchemy import bindparam, func, select, text

from core.config import Settings
from core.metrics import AnalyticsMetrics
from db.models import (
    DefectProjection,
    DefectStatusHistory,
    IssueProjection,
    ProjectProjection,
    ReconciliationRun,
    SprintIssueProjection,
    SprintProjection,
    WorkspaceProjection,
    utcnow,
)
from db.session import DatabaseManager
from services.defect_sync_utils import (
    as_uuid as _as_uuid,
    extract_defect_status_transition,
    primary_table_exists,
)

logger = logging.getLogger(__name__)


@dataclass(frozen=True)
class ReconciliationDiscrepancy:
    entity_type: str
    entity_id: str
    workspace_id: str | None
    kind: str  # missing_projection | orphaned_projection | field_mismatch | aggregate_mismatch
    details: dict[str, Any]


@dataclass(frozen=True)
class ReconciliationReport:
    run_id: UUID
    workspace_id: UUID | None
    scan_status: str  # COMPLETED | INCOMPLETE_BOUNDED | FAILED
    complete: bool
    scanned_rows: int
    total_discrepancies: int
    summary_counts: dict[str, Any]
    discrepancies: list[dict[str, Any]]
    checked_at: str
    error: str | None = None

    def to_dict(self) -> dict[str, Any]:
        return asdict(self)


def _empty_defect_stats() -> dict[str, int]:
    return {
        "source_defect_count": 0,
        "projected_defect_count": 0,
        "missing_defects": 0,
        "stale_defects": 0,
        "archive_mismatches": 0,
        "status_mismatches": 0,
        "workspace_mismatches": 0,
        "orphaned_defects": 0,
        "history_mismatches": 0,
    }


class AnalyticsReconciliationService:
    """Read-only drift detection comparing authoritative primary domain tables vs analytics projections."""

    def __init__(
        self,
        settings: Settings,
        db_manager: DatabaseManager,
        *,
        metrics: AnalyticsMetrics | None = None,
    ) -> None:
        self._settings = settings
        self._db_manager = db_manager
        self._metrics = metrics or AnalyticsMetrics()

    def _tbl(self, name: str, is_postgres: bool) -> str:
        if is_postgres:
            return f'"{self._settings.primary_database_schema}".{name}'
        return name

    async def get_latest_run(self) -> ReconciliationRun | None:
        async with self._db_manager.session_factory() as session:
            return await session.scalar(
                select(ReconciliationRun).order_by(ReconciliationRun.started_at.desc()).limit(1)
            )

    async def reconcile(
        self,
        *,
        workspace_id: UUID | None = None,
        batch_size: int | None = None,
        max_mismatches: int | None = None,
        max_scan_rows: int | None = None,
    ) -> ReconciliationReport:
        effective_batch = batch_size or self._settings.reconciliation_default_batch_size
        effective_max_mismatches = max_mismatches or self._settings.reconciliation_max_mismatches
        effective_max_scan = max_scan_rows or self._settings.reconciliation_max_scan_rows
        run_id = uuid4()
        started_at = utcnow()
        discrepancies: list[ReconciliationDiscrepancy] = []
        truncated = False
        scanned_rows = 0

        try:
            summary_counts = await self._compare_counts_and_aggregates(
                workspace_id, effective_max_mismatches, discrepancies
            )
            if len(discrepancies) >= effective_max_mismatches:
                truncated = True

            if not truncated:
                t_proj, n_proj = await self._compare_projects(
                    workspace_id, effective_batch, effective_max_mismatches, effective_max_scan - scanned_rows, discrepancies
                )
                scanned_rows += n_proj
                truncated |= t_proj

            if not truncated:
                t_iss, n_iss = await self._compare_issues(
                    workspace_id, effective_batch, effective_max_mismatches, effective_max_scan - scanned_rows, discrepancies
                )
                scanned_rows += n_iss
                truncated |= t_iss

            if not truncated:
                t_spr, n_spr = await self._compare_sprints(
                    workspace_id, effective_batch, effective_max_mismatches, effective_max_scan - scanned_rows, discrepancies
                )
                scanned_rows += n_spr
                truncated |= t_spr

            if not truncated:
                t_def, n_def, defect_stats = await self._compare_defects(
                    workspace_id, effective_batch, effective_max_mismatches, effective_max_scan - scanned_rows, discrepancies
                )
                scanned_rows += n_def
                truncated |= t_def
            else:
                defect_stats = _empty_defect_stats()

            if not truncated and defect_stats is not None:
                t_dhist, n_dhist, hist_mismatches = await self._compare_defect_history(
                    workspace_id, effective_batch, effective_max_mismatches, effective_max_scan - scanned_rows, discrepancies
                )
                scanned_rows += n_dhist
                truncated |= t_dhist
                defect_stats["history_mismatches"] = hist_mismatches

            if defect_stats is not None:
                defect_counts = summary_counts.get("defects") or {}
                defect_stats["source_defect_count"] = int(defect_counts.get("primary", 0))
                defect_stats["projected_defect_count"] = int(defect_counts.get("analytics", 0))
                summary_counts["defect_stats"] = defect_stats

            scan_status = "INCOMPLETE_BOUNDED" if truncated else "COMPLETED"
            total = len(discrepancies)
            self._metrics.record_reconciliation(total)

            await self._record_run(
                run_id=run_id,
                workspace_id=workspace_id,
                status=scan_status,
                total_discrepancies=total,
                started_at=started_at,
                error=None,
            )

            return ReconciliationReport(
                run_id=run_id,
                workspace_id=workspace_id,
                scan_status=scan_status,
                complete=(scan_status == "COMPLETED"),
                scanned_rows=scanned_rows,
                total_discrepancies=total,
                summary_counts=summary_counts,
                discrepancies=[asdict(d) for d in discrepancies],
                checked_at=utcnow().isoformat(),
            )
        except Exception as exc:
            error_msg = str(exc)[:1000]
            logger.error("Analytics reconciliation failed: %s", error_msg)
            try:
                await self._record_run(
                    run_id=run_id,
                    workspace_id=workspace_id,
                    status="FAILED",
                    total_discrepancies=len(discrepancies),
                    started_at=started_at,
                    error=error_msg,
                )
            except Exception:
                pass
            return ReconciliationReport(
                run_id=run_id,
                workspace_id=workspace_id,
                scan_status="FAILED",
                complete=False,
                scanned_rows=scanned_rows,
                total_discrepancies=len(discrepancies),
                summary_counts={},
                discrepancies=[asdict(d) for d in discrepancies],
                checked_at=utcnow().isoformat(),
                error="Reconciliation scan failed due to database unavailability",
            )

    async def _compare_counts_and_aggregates(
        self,
        workspace_id: UUID | None,
        max_mismatches: int,
        discrepancies: list[ReconciliationDiscrepancy],
    ) -> dict[str, Any]:
        async with self._db_manager.primary_session_factory() as p_session:
            is_pg = p_session.get_bind().dialect.name == "postgresql"
            ws_tbl = self._tbl("workspaces", is_pg)
            proj_tbl = self._tbl("projects", is_pg)
            iss_tbl = self._tbl("issues", is_pg)
            spr_tbl = self._tbl("sprints", is_pg)
            si_tbl = self._tbl("sprint_issues", is_pg)
            params: dict[str, Any] = {}
            if workspace_id is not None:
                params["ws_id"] = str(workspace_id) if not is_pg else workspace_id

            ws_where = "WHERE id = :ws_id" if workspace_id is not None else ""
            p_where = "WHERE workspace_id = :ws_id" if workspace_id is not None else ""
            j_where = "WHERE p.workspace_id = :ws_id" if workspace_id is not None else ""

            p_ws = int((await p_session.execute(text(f"SELECT COUNT(*) FROM {ws_tbl} {ws_where}"), params)).scalar_one())
            p_proj = int((await p_session.execute(text(f"SELECT COUNT(*) FROM {proj_tbl} {p_where}"), params)).scalar_one())
            p_iss = int((await p_session.execute(text(f"SELECT COUNT(*) FROM {iss_tbl} i JOIN {proj_tbl} p ON p.id = i.project_id {j_where}"), params)).scalar_one())
            p_spr = int((await p_session.execute(text(f"SELECT COUNT(*) FROM {spr_tbl} s JOIN {proj_tbl} p ON p.id = s.project_id {j_where}"), params)).scalar_one())
            p_si = int((await p_session.execute(text(f"SELECT COUNT(*) FROM {si_tbl} si JOIN {spr_tbl} s ON s.id = si.sprint_id JOIN {proj_tbl} p ON p.id = s.project_id {j_where}"), params)).scalar_one())

            p_status_rows = (
                await p_session.execute(
                    text(
                        f"SELECT i.status, COUNT(*) AS cnt FROM {iss_tbl} i "
                        f"JOIN {proj_tbl} p ON p.id = i.project_id {j_where} GROUP BY i.status"
                    ),
                    params,
                )
            ).mappings().all()
            p_by_status = {str(r["status"]): int(r["cnt"]) for r in p_status_rows}

            p_prio_rows = (
                await p_session.execute(
                    text(
                        f"SELECT i.priority, COUNT(*) AS cnt FROM {iss_tbl} i "
                        f"JOIN {proj_tbl} p ON p.id = i.project_id {j_where} GROUP BY i.priority"
                    ),
                    params,
                )
            ).mappings().all()
            p_by_priority = {str(r["priority"]): int(r["cnt"]) for r in p_prio_rows}

            has_defects = await primary_table_exists(
                p_session, is_pg, self._settings.primary_database_schema, "defects"
            )
            has_defect_activities = has_defects and await primary_table_exists(
                p_session, is_pg, self._settings.primary_database_schema, "defect_activities"
            )
            p_def = 0
            p_def_by_status: dict[str, int] = {}
            p_def_hist = 0
            if has_defects:
                def_tbl = self._tbl("defects", is_pg)
                p_def = int(
                    (await p_session.execute(text(f"SELECT COUNT(*) FROM {def_tbl} {p_where}"), params)).scalar_one()
                )
                p_def_status_rows = (
                    await p_session.execute(
                        text(
                            f"SELECT status, COUNT(*) AS cnt FROM {def_tbl} {p_where} GROUP BY status"
                        ),
                        params,
                    )
                ).mappings().all()
                p_def_by_status = {str(r["status"]): int(r["cnt"]) for r in p_def_status_rows if r["status"] is not None}
            if has_defect_activities:
                da_tbl = self._tbl("defect_activities", is_pg)
                def_tbl = self._tbl("defects", is_pg)
                da_where = (
                    "WHERE da.field_name = 'status' AND d.workspace_id = :ws_id"
                    if workspace_id is not None
                    else "WHERE da.field_name = 'status'"
                )
                p_def_hist = int(
                    (
                        await p_session.execute(
                            text(
                                f"SELECT COUNT(*) FROM {da_tbl} da "
                                f"JOIN {def_tbl} d ON d.id = da.defect_id {da_where}"
                            ),
                            params,
                        )
                    ).scalar_one()
                )

        async with self._db_manager.session_factory() as a_session:
            ws_f = [WorkspaceProjection.is_deleted.is_(False)]
            pr_f = [ProjectProjection.is_deleted.is_(False)]
            is_f = [IssueProjection.is_deleted.is_(False)]
            sp_f = [SprintProjection.is_deleted.is_(False)]
            si_f = [SprintIssueProjection.is_active.is_(True)]
            if workspace_id is not None:
                ws_f.append(WorkspaceProjection.workspace_id == workspace_id)
                pr_f.append(ProjectProjection.workspace_id == workspace_id)
                is_f.append(IssueProjection.workspace_id == workspace_id)
                sp_f.append(SprintProjection.workspace_id == workspace_id)
                si_f.append(SprintIssueProjection.workspace_id == workspace_id)

            a_ws = int(await a_session.scalar(select(func.count()).select_from(WorkspaceProjection).where(*ws_f)) or 0)
            a_proj = int(await a_session.scalar(select(func.count()).select_from(ProjectProjection).where(*pr_f)) or 0)
            a_iss = int(await a_session.scalar(select(func.count()).select_from(IssueProjection).where(*is_f)) or 0)
            a_spr = int(await a_session.scalar(select(func.count()).select_from(SprintProjection).where(*sp_f)) or 0)
            a_si = int(await a_session.scalar(select(func.count()).select_from(SprintIssueProjection).where(*si_f)) or 0)

            a_status_rows = (
                await a_session.execute(
                    select(IssueProjection.status, func.count()).where(*is_f).group_by(IssueProjection.status)
                )
            ).all()
            a_by_status = {str(st): int(cnt) for st, cnt in a_status_rows if st is not None}

            a_prio_rows = (
                await a_session.execute(
                    select(IssueProjection.priority, func.count()).where(*is_f).group_by(IssueProjection.priority)
                )
            ).all()
            a_by_priority = {str(pr): int(cnt) for pr, cnt in a_prio_rows if pr is not None}

            df_f = [DefectProjection.workspace_id == workspace_id] if workspace_id is not None else []
            dh_f = [DefectStatusHistory.workspace_id == workspace_id] if workspace_id is not None else []
            a_def = int(await a_session.scalar(select(func.count()).select_from(DefectProjection).where(*df_f)) or 0)
            a_def_status_rows = (
                await a_session.execute(
                    select(DefectProjection.status, func.count()).where(*df_f).group_by(DefectProjection.status)
                )
            ).all()
            a_def_by_status = {str(st): int(cnt) for st, cnt in a_def_status_rows if st is not None}
            a_def_hist = int(
                await a_session.scalar(select(func.count()).select_from(DefectStatusHistory).where(*dh_f)) or 0
            )

        ws_str = str(workspace_id) if workspace_id else None
        for key in sorted(set(p_by_status) | set(a_by_status)):
            if len(discrepancies) >= max_mismatches:
                break
            pv = p_by_status.get(key, 0)
            av = a_by_status.get(key, 0)
            if pv != av:
                discrepancies.append(
                    ReconciliationDiscrepancy(
                        entity_type="issue_aggregate",
                        entity_id=f"status:{key}",
                        workspace_id=ws_str,
                        kind="aggregate_mismatch",
                        details={"group": "status", "key": key, "primary": pv, "analytics": av},
                    )
                )

        for key in sorted(set(p_by_priority) | set(a_by_priority)):
            if len(discrepancies) >= max_mismatches:
                break
            pv = p_by_priority.get(key, 0)
            av = a_by_priority.get(key, 0)
            if pv != av:
                discrepancies.append(
                    ReconciliationDiscrepancy(
                        entity_type="issue_aggregate",
                        entity_id=f"priority:{key}",
                        workspace_id=ws_str,
                        kind="aggregate_mismatch",
                        details={"group": "priority", "key": key, "primary": pv, "analytics": av},
                    )
                )

        if has_defects:
            for key in sorted(set(p_def_by_status) | set(a_def_by_status)):
                if len(discrepancies) >= max_mismatches:
                    break
                pv = p_def_by_status.get(key, 0)
                av = a_def_by_status.get(key, 0)
                if pv != av:
                    discrepancies.append(
                        ReconciliationDiscrepancy(
                            entity_type="defect_aggregate",
                            entity_id=f"status:{key}",
                            workspace_id=ws_str,
                            kind="aggregate_mismatch",
                            details={"group": "status", "key": key, "primary": pv, "analytics": av},
                        )
                    )

        counts: dict[str, Any] = {
            "workspaces": {"primary": p_ws, "analytics": a_ws},
            "projects": {"primary": p_proj, "analytics": a_proj},
            "issues": {"primary": p_iss, "analytics": a_iss},
            "sprints": {"primary": p_spr, "analytics": a_spr},
            "sprint_issues": {"primary": p_si, "analytics": a_si},
            "issues_by_status": {"primary": p_by_status, "analytics": a_by_status},
            "issues_by_priority": {"primary": p_by_priority, "analytics": a_by_priority},
        }
        if has_defects:
            counts["defects"] = {"primary": p_def, "analytics": a_def}
            counts["defects_by_status"] = {"primary": p_def_by_status, "analytics": a_def_by_status}
            if has_defect_activities:
                counts["defect_history"] = {"primary": p_def_hist, "analytics": a_def_hist}
        return counts

    async def _compare_projects(
        self,
        workspace_id: UUID | None,
        batch_size: int,
        max_mismatches: int,
        remaining_scan_budget: int,
        discrepancies: list[ReconciliationDiscrepancy],
    ) -> tuple[bool, int]:
        last_id: Any = None
        scanned = 0
        seen_primary_ids: set[UUID] = set()

        while True:
            if remaining_scan_budget - scanned <= 0:
                return True, scanned
            take = min(batch_size, remaining_scan_budget - scanned)

            async with self._db_manager.primary_session_factory() as p_session:
                is_pg = p_session.get_bind().dialect.name == "postgresql"
                proj_tbl = self._tbl("projects", is_pg)
                clauses: list[str] = []
                params: dict[str, Any] = {"limit": take}
                if workspace_id is not None:
                    clauses.append("workspace_id = :ws_id")
                    params["ws_id"] = str(workspace_id) if not is_pg else workspace_id
                if last_id is not None:
                    clauses.append("id > :last_id")
                    params["last_id"] = last_id
                where_sql = f"WHERE {' AND '.join(clauses)}" if clauses else ""
                primary_rows = (
                    await p_session.execute(
                        text(
                            f"SELECT id, workspace_id, name, status FROM {proj_tbl} "
                            f"{where_sql} ORDER BY id ASC LIMIT :limit"
                        ),
                        params,
                    )
                ).mappings().all()

            if not primary_rows:
                break

            scanned += len(primary_rows)
            batch_ids = [_as_uuid(r["id"]) for r in primary_rows if _as_uuid(r["id"]) is not None]
            seen_primary_ids.update(batch_ids)  # type: ignore[arg-type]

            async with self._db_manager.session_factory() as a_session:
                analytics_rows = list(
                    await a_session.scalars(
                        select(ProjectProjection).where(
                            ProjectProjection.project_id.in_(batch_ids),
                            ProjectProjection.is_deleted.is_(False),
                        )
                    )
                )
            analytics_by_id = {r.project_id: r for r in analytics_rows}

            for pr in primary_rows:
                if len(discrepancies) >= max_mismatches:
                    return True, scanned
                pid = _as_uuid(pr["id"])
                ar = analytics_by_id.get(pid)  # type: ignore[arg-type]
                if ar is None:
                    discrepancies.append(
                        ReconciliationDiscrepancy(
                            entity_type="project",
                            entity_id=str(pid),
                            workspace_id=str(pr["workspace_id"]),
                            kind="missing_projection",
                            details={"status": pr["status"]},
                        )
                    )
                elif ar.status != pr["status"] or ar.name != pr["name"]:
                    discrepancies.append(
                        ReconciliationDiscrepancy(
                            entity_type="project",
                            entity_id=str(pid),
                            workspace_id=str(pr["workspace_id"]),
                            kind="field_mismatch",
                            details={"primary_status": pr["status"], "analytics_status": ar.status},
                        )
                    )

            last_id = primary_rows[-1]["id"]
            if len(primary_rows) < take:
                break
            if remaining_scan_budget - scanned <= 0:
                return True, scanned

        # Check for orphaned analytics projections (not in primary) in bounded batches
        last_a_id: UUID | None = None
        while True:
            async with self._db_manager.session_factory() as a_session:
                stmt = select(ProjectProjection).where(ProjectProjection.is_deleted.is_(False))
                if workspace_id is not None:
                    stmt = stmt.where(ProjectProjection.workspace_id == workspace_id)
                if last_a_id is not None:
                    stmt = stmt.where(ProjectProjection.project_id > last_a_id)
                a_rows = list(
                    await a_session.scalars(stmt.order_by(ProjectProjection.project_id.asc()).limit(batch_size))
                )
            if not a_rows:
                break
            for ar in a_rows:
                if len(discrepancies) >= max_mismatches:
                    return True, scanned
                if ar.project_id not in seen_primary_ids:
                    discrepancies.append(
                        ReconciliationDiscrepancy(
                            entity_type="project",
                            entity_id=str(ar.project_id),
                            workspace_id=str(ar.workspace_id),
                            kind="orphaned_projection",
                            details={"analytics_status": ar.status},
                        )
                    )
            last_a_id = a_rows[-1].project_id
            if len(a_rows) < batch_size:
                break

        return False, scanned

    async def _compare_issues(
        self,
        workspace_id: UUID | None,
        batch_size: int,
        max_mismatches: int,
        remaining_scan_budget: int,
        discrepancies: list[ReconciliationDiscrepancy],
    ) -> tuple[bool, int]:
        last_id: Any = None
        scanned = 0
        seen_primary_ids: set[UUID] = set()

        while True:
            if remaining_scan_budget - scanned <= 0:
                return True, scanned
            take = min(batch_size, remaining_scan_budget - scanned)

            async with self._db_manager.primary_session_factory() as p_session:
                is_pg = p_session.get_bind().dialect.name == "postgresql"
                iss_tbl = self._tbl("issues", is_pg)
                proj_tbl = self._tbl("projects", is_pg)
                clauses: list[str] = []
                params: dict[str, Any] = {"limit": take}
                if workspace_id is not None:
                    clauses.append("p.workspace_id = :ws_id")
                    params["ws_id"] = str(workspace_id) if not is_pg else workspace_id
                if last_id is not None:
                    clauses.append("i.id > :last_id")
                    params["last_id"] = last_id
                where_sql = f"WHERE {' AND '.join(clauses)}" if clauses else ""
                primary_rows = (
                    await p_session.execute(
                        text(
                            f"SELECT i.id, p.workspace_id, i.status, i.priority, i.assignee_id "
                            f"FROM {iss_tbl} i JOIN {proj_tbl} p ON p.id = i.project_id "
                            f"{where_sql} ORDER BY i.id ASC LIMIT :limit"
                        ),
                        params,
                    )
                ).mappings().all()

            if not primary_rows:
                break

            scanned += len(primary_rows)
            batch_ids = [_as_uuid(r["id"]) for r in primary_rows if _as_uuid(r["id"]) is not None]
            seen_primary_ids.update(batch_ids)  # type: ignore[arg-type]

            async with self._db_manager.session_factory() as a_session:
                analytics_rows = list(
                    await a_session.scalars(
                        select(IssueProjection).where(
                            IssueProjection.issue_id.in_(batch_ids),
                            IssueProjection.is_deleted.is_(False),
                        )
                    )
                )
            analytics_by_id = {r.issue_id: r for r in analytics_rows}

            for pr in primary_rows:
                if len(discrepancies) >= max_mismatches:
                    return True, scanned
                iid = _as_uuid(pr["id"])
                ar = analytics_by_id.get(iid)  # type: ignore[arg-type]
                if ar is None:
                    discrepancies.append(
                        ReconciliationDiscrepancy(
                            entity_type="issue",
                            entity_id=str(iid),
                            workspace_id=str(pr["workspace_id"]),
                            kind="missing_projection",
                            details={"status": pr["status"], "priority": pr["priority"]},
                        )
                    )
                elif (
                    ar.status != pr["status"]
                    or ar.priority != pr["priority"]
                    or ar.assignee_id != _as_uuid(pr["assignee_id"])
                ):
                    discrepancies.append(
                        ReconciliationDiscrepancy(
                            entity_type="issue",
                            entity_id=str(iid),
                            workspace_id=str(pr["workspace_id"]),
                            kind="field_mismatch",
                            details={
                                "primary_status": pr["status"],
                                "analytics_status": ar.status,
                                "primary_priority": pr["priority"],
                                "analytics_priority": ar.priority,
                            },
                        )
                    )

            last_id = primary_rows[-1]["id"]
            if len(primary_rows) < take:
                break
            if remaining_scan_budget - scanned <= 0:
                return True, scanned

        last_a_id: UUID | None = None
        while True:
            async with self._db_manager.session_factory() as a_session:
                stmt = select(IssueProjection).where(IssueProjection.is_deleted.is_(False))
                if workspace_id is not None:
                    stmt = stmt.where(IssueProjection.workspace_id == workspace_id)
                if last_a_id is not None:
                    stmt = stmt.where(IssueProjection.issue_id > last_a_id)
                a_rows = list(
                    await a_session.scalars(stmt.order_by(IssueProjection.issue_id.asc()).limit(batch_size))
                )
            if not a_rows:
                break
            for ar in a_rows:
                if len(discrepancies) >= max_mismatches:
                    return True, scanned
                if ar.issue_id not in seen_primary_ids:
                    discrepancies.append(
                        ReconciliationDiscrepancy(
                            entity_type="issue",
                            entity_id=str(ar.issue_id),
                            workspace_id=str(ar.workspace_id),
                            kind="orphaned_projection",
                            details={"analytics_status": ar.status},
                        )
                    )
            last_a_id = a_rows[-1].issue_id
            if len(a_rows) < batch_size:
                break

        return False, scanned

    async def _compare_sprints(
        self,
        workspace_id: UUID | None,
        batch_size: int,
        max_mismatches: int,
        remaining_scan_budget: int,
        discrepancies: list[ReconciliationDiscrepancy],
    ) -> tuple[bool, int]:
        last_id: Any = None
        scanned = 0
        seen_primary_ids: set[UUID] = set()

        while True:
            if remaining_scan_budget - scanned <= 0:
                return True, scanned
            take = min(batch_size, remaining_scan_budget - scanned)

            async with self._db_manager.primary_session_factory() as p_session:
                is_pg = p_session.get_bind().dialect.name == "postgresql"
                spr_tbl = self._tbl("sprints", is_pg)
                proj_tbl = self._tbl("projects", is_pg)
                clauses: list[str] = []
                params: dict[str, Any] = {"limit": take}
                if workspace_id is not None:
                    clauses.append("p.workspace_id = :ws_id")
                    params["ws_id"] = str(workspace_id) if not is_pg else workspace_id
                if last_id is not None:
                    clauses.append("s.id > :last_id")
                    params["last_id"] = last_id
                where_sql = f"WHERE {' AND '.join(clauses)}" if clauses else ""
                primary_rows = (
                    await p_session.execute(
                        text(
                            f"SELECT s.id, p.workspace_id, s.status, s.name "
                            f"FROM {spr_tbl} s JOIN {proj_tbl} p ON p.id = s.project_id "
                            f"{where_sql} ORDER BY s.id ASC LIMIT :limit"
                        ),
                        params,
                    )
                ).mappings().all()

            if not primary_rows:
                break

            scanned += len(primary_rows)
            batch_ids = [_as_uuid(r["id"]) for r in primary_rows if _as_uuid(r["id"]) is not None]
            seen_primary_ids.update(batch_ids)  # type: ignore[arg-type]

            async with self._db_manager.session_factory() as a_session:
                analytics_rows = list(
                    await a_session.scalars(
                        select(SprintProjection).where(
                            SprintProjection.sprint_id.in_(batch_ids),
                            SprintProjection.is_deleted.is_(False),
                        )
                    )
                )
            analytics_by_id = {r.sprint_id: r for r in analytics_rows}

            for pr in primary_rows:
                if len(discrepancies) >= max_mismatches:
                    return True, scanned
                sid = _as_uuid(pr["id"])
                ar = analytics_by_id.get(sid)  # type: ignore[arg-type]
                if ar is None:
                    discrepancies.append(
                        ReconciliationDiscrepancy(
                            entity_type="sprint",
                            entity_id=str(sid),
                            workspace_id=str(pr["workspace_id"]),
                            kind="missing_projection",
                            details={"status": pr["status"]},
                        )
                    )
                elif ar.status != pr["status"] or ar.name != pr["name"]:
                    discrepancies.append(
                        ReconciliationDiscrepancy(
                            entity_type="sprint",
                            entity_id=str(sid),
                            workspace_id=str(pr["workspace_id"]),
                            kind="field_mismatch",
                            details={"primary_status": pr["status"], "analytics_status": ar.status},
                        )
                    )

            last_id = primary_rows[-1]["id"]
            if len(primary_rows) < take:
                break
            if remaining_scan_budget - scanned <= 0:
                return True, scanned

        last_a_id: UUID | None = None
        while True:
            async with self._db_manager.session_factory() as a_session:
                stmt = select(SprintProjection).where(SprintProjection.is_deleted.is_(False))
                if workspace_id is not None:
                    stmt = stmt.where(SprintProjection.workspace_id == workspace_id)
                if last_a_id is not None:
                    stmt = stmt.where(SprintProjection.sprint_id > last_a_id)
                a_rows = list(
                    await a_session.scalars(stmt.order_by(SprintProjection.sprint_id.asc()).limit(batch_size))
                )
            if not a_rows:
                break
            for ar in a_rows:
                if len(discrepancies) >= max_mismatches:
                    return True, scanned
                if ar.sprint_id not in seen_primary_ids:
                    discrepancies.append(
                        ReconciliationDiscrepancy(
                            entity_type="sprint",
                            entity_id=str(ar.sprint_id),
                            workspace_id=str(ar.workspace_id),
                            kind="orphaned_projection",
                            details={"analytics_status": ar.status},
                        )
                    )
            last_a_id = a_rows[-1].sprint_id
            if len(a_rows) < batch_size:
                break

        return False, scanned

    async def _compare_defects(
        self,
        workspace_id: UUID | None,
        batch_size: int,
        max_mismatches: int,
        remaining_scan_budget: int,
        discrepancies: list[ReconciliationDiscrepancy],
    ) -> tuple[bool, int, dict[str, int] | None]:
        stats = _empty_defect_stats()
        last_id: Any = None
        scanned = 0
        seen_primary_ids: set[UUID] = set()

        async with self._db_manager.primary_session_factory() as p_check:
            is_pg_check = p_check.get_bind().dialect.name == "postgresql"
            if not await primary_table_exists(
                p_check, is_pg_check, self._settings.primary_database_schema, "defects"
            ):
                return False, 0, None

        while True:
            if remaining_scan_budget - scanned <= 0:
                return True, scanned, stats
            take = min(batch_size, remaining_scan_budget - scanned)

            async with self._db_manager.primary_session_factory() as p_session:
                is_pg = p_session.get_bind().dialect.name == "postgresql"
                def_tbl = self._tbl("defects", is_pg)
                clauses: list[str] = []
                params: dict[str, Any] = {"limit": take}
                if workspace_id is not None:
                    clauses.append("workspace_id = :ws_id")
                    params["ws_id"] = str(workspace_id) if not is_pg else workspace_id
                if last_id is not None:
                    clauses.append("id > :last_id")
                    params["last_id"] = last_id
                where_sql = f"WHERE {' AND '.join(clauses)}" if clauses else ""
                primary_rows = (
                    await p_session.execute(
                        text(
                            f"SELECT id, workspace_id, project_id, defect_key, status, severity, "
                            f"priority, resolution_type, reopen_count, assignee_id, qa_owner_id, "
                            f"is_archived FROM {def_tbl} {where_sql} ORDER BY id ASC LIMIT :limit"
                        ),
                        params,
                    )
                ).mappings().all()

            if not primary_rows:
                break

            scanned += len(primary_rows)
            batch_ids = [_as_uuid(r["id"]) for r in primary_rows if _as_uuid(r["id"]) is not None]
            seen_primary_ids.update(batch_ids)  # type: ignore[arg-type]

            async with self._db_manager.session_factory() as a_session:
                analytics_rows = list(
                    await a_session.scalars(
                        select(DefectProjection).where(DefectProjection.defect_id.in_(batch_ids))
                    )
                )
            analytics_by_id = {r.defect_id: r for r in analytics_rows}

            for pr in primary_rows:
                if len(discrepancies) >= max_mismatches:
                    return True, scanned, stats
                did = _as_uuid(pr["id"])
                if did is None:
                    continue
                p_ws_id = _as_uuid(pr["workspace_id"])
                p_archived = bool(pr["is_archived"])
                ar = analytics_by_id.get(did)
                if ar is None:
                    stats["missing_defects"] += 1
                    discrepancies.append(
                        ReconciliationDiscrepancy(
                            entity_type="defect",
                            entity_id=str(did),
                            workspace_id=str(p_ws_id) if p_ws_id else None,
                            kind="missing_projection",
                            details={"status": pr["status"], "is_archived": p_archived},
                        )
                    )
                    continue

                mismatched_fields: list[str] = []
                details: dict[str, Any] = {}
                if ar.workspace_id != p_ws_id:
                    stats["workspace_mismatches"] += 1
                    mismatched_fields.append("workspace_id")
                    details["primary_workspace_id"] = str(p_ws_id) if p_ws_id else None
                    details["analytics_workspace_id"] = str(ar.workspace_id)
                if ar.status != pr["status"]:
                    stats["status_mismatches"] += 1
                    mismatched_fields.append("status")
                    details["primary_status"] = pr["status"]
                    details["analytics_status"] = ar.status
                if bool(ar.is_archived) != p_archived:
                    stats["archive_mismatches"] += 1
                    mismatched_fields.append("is_archived")
                    details["primary_is_archived"] = p_archived
                    details["analytics_is_archived"] = bool(ar.is_archived)
                if ar.project_id != _as_uuid(pr["project_id"]):
                    mismatched_fields.append("project_id")
                if ar.defect_key != pr["defect_key"]:
                    mismatched_fields.append("defect_key")
                if ar.severity != pr["severity"]:
                    mismatched_fields.append("severity")
                if ar.priority != pr["priority"]:
                    mismatched_fields.append("priority")
                if ar.resolution_type != pr["resolution_type"]:
                    mismatched_fields.append("resolution_type")
                if int(ar.reopen_count or 0) != int(pr["reopen_count"] or 0):
                    mismatched_fields.append("reopen_count")
                if ar.assignee_id != _as_uuid(pr["assignee_id"]):
                    mismatched_fields.append("assignee_id")
                if ar.qa_owner_id != _as_uuid(pr["qa_owner_id"]):
                    mismatched_fields.append("qa_owner_id")

                if mismatched_fields:
                    stats["stale_defects"] += 1
                    details["mismatched_fields"] = mismatched_fields
                    discrepancies.append(
                        ReconciliationDiscrepancy(
                            entity_type="defect",
                            entity_id=str(did),
                            workspace_id=str(p_ws_id) if p_ws_id else None,
                            kind="field_mismatch",
                            details=details,
                        )
                    )

            last_id = primary_rows[-1]["id"]
            if len(primary_rows) < take:
                break
            if remaining_scan_budget - scanned <= 0:
                return True, scanned, stats

        # Detect orphaned defect projections (exist in analytics, absent from primary)
        last_a_id: UUID | None = None
        while True:
            async with self._db_manager.session_factory() as a_session:
                stmt = select(DefectProjection)
                if workspace_id is not None:
                    stmt = stmt.where(DefectProjection.workspace_id == workspace_id)
                if last_a_id is not None:
                    stmt = stmt.where(DefectProjection.defect_id > last_a_id)
                a_rows = list(
                    await a_session.scalars(stmt.order_by(DefectProjection.defect_id.asc()).limit(batch_size))
                )
            if not a_rows:
                break
            for ar in a_rows:
                if len(discrepancies) >= max_mismatches:
                    return True, scanned, stats
                if ar.defect_id not in seen_primary_ids:
                    stats["orphaned_defects"] += 1
                    discrepancies.append(
                        ReconciliationDiscrepancy(
                            entity_type="defect",
                            entity_id=str(ar.defect_id),
                            workspace_id=str(ar.workspace_id),
                            kind="orphaned_projection",
                            details={"analytics_status": ar.status, "is_archived": bool(ar.is_archived)},
                        )
                    )
            last_a_id = a_rows[-1].defect_id
            if len(a_rows) < batch_size:
                break

        return False, scanned, stats

    async def _compare_defect_history(
        self,
        workspace_id: UUID | None,
        batch_size: int,
        max_mismatches: int,
        remaining_scan_budget: int,
        discrepancies: list[ReconciliationDiscrepancy],
    ) -> tuple[bool, int, int]:
        """Compare authoritative defect status transitions (defect_activities where field_name='status')
        against analytics.defect_status_history per defect in bounded batches.
        """
        async with self._db_manager.primary_session_factory() as p_check:
            is_pg_check = p_check.get_bind().dialect.name == "postgresql"
            if not await primary_table_exists(
                p_check, is_pg_check, self._settings.primary_database_schema, "defect_activities"
            ) or not await primary_table_exists(
                p_check, is_pg_check, self._settings.primary_database_schema, "defects"
            ):
                return False, 0, 0

        mismatches = 0
        scanned = 0
        last_id: Any = None
        seen_defect_ids: set[UUID] = set()

        while True:
            if remaining_scan_budget - scanned <= 0:
                return True, scanned, mismatches
            take = min(batch_size, remaining_scan_budget - scanned)

            async with self._db_manager.primary_session_factory() as p_session:
                is_pg = p_session.get_bind().dialect.name == "postgresql"
                def_tbl = self._tbl("defects", is_pg)
                da_tbl = self._tbl("defect_activities", is_pg)
                clauses: list[str] = []
                params: dict[str, Any] = {"limit": take}
                if workspace_id is not None:
                    clauses.append("workspace_id = :ws_id")
                    params["ws_id"] = str(workspace_id) if not is_pg else workspace_id
                if last_id is not None:
                    clauses.append("id > :last_id")
                    params["last_id"] = last_id
                where_sql = f"WHERE {' AND '.join(clauses)}" if clauses else ""
                defect_rows = (
                    await p_session.execute(
                        text(
                            f"SELECT id, workspace_id FROM {def_tbl} "
                            f"{where_sql} ORDER BY id ASC LIMIT :limit"
                        ),
                        params,
                    )
                ).mappings().all()

                if not defect_rows:
                    break

                batch_ids = [_as_uuid(r["id"]) for r in defect_rows if _as_uuid(r["id"]) is not None]
                ws_by_defect = {_as_uuid(r["id"]): _as_uuid(r["workspace_id"]) for r in defect_rows}
                seen_defect_ids.update(batch_ids)  # type: ignore[arg-type]

                id_params = list(batch_ids) if is_pg else [str(d) for d in batch_ids]

                act_rows = (
                    await p_session.execute(
                        text(
                            f"SELECT id, defect_id, previous_value, new_value, metadata, created_at "
                            f"FROM {da_tbl} WHERE field_name = 'status' AND defect_id IN :ids "
                            f"ORDER BY defect_id ASC, created_at ASC, id ASC"
                        ).bindparams(bindparam("ids", expanding=True)),
                        {"ids": id_params},
                    )
                ).mappings().all()

            scanned += len(defect_rows)
            expected_by_defect: dict[UUID, list[tuple[str | None, str]]] = defaultdict(list)
            for ar in act_rows:
                did = _as_uuid(ar["defect_id"])
                if did is None:
                    continue
                transition = extract_defect_status_transition(ar)
                if transition is not None:
                    expected_by_defect[did].append((transition[0], transition[1]))

            async with self._db_manager.session_factory() as a_session:
                hist_rows = list(
                    await a_session.scalars(
                        select(DefectStatusHistory)
                        .where(DefectStatusHistory.defect_id.in_(batch_ids))
                        .order_by(
                            DefectStatusHistory.defect_id.asc(),
                            DefectStatusHistory.occurred_at.asc(),
                            DefectStatusHistory.id.asc(),
                        )
                    )
                )
            actual_by_defect: dict[UUID, list[tuple[str | None, str]]] = defaultdict(list)
            for hr in hist_rows:
                actual_by_defect[hr.defect_id].append((hr.from_status, hr.to_status))

            for did in batch_ids:
                if did is None:
                    continue
                expected = expected_by_defect.get(did, [])
                actual = actual_by_defect.get(did, [])
                if expected != actual:
                    if len(discrepancies) >= max_mismatches:
                        return True, scanned, mismatches
                    mismatches += 1
                    exp_counts = Counter(expected)
                    act_counts = Counter(actual)
                    has_duplicates = any(act_counts[k] > exp_counts[k] for k in act_counts)
                    discrepancies.append(
                        ReconciliationDiscrepancy(
                            entity_type="defect_history",
                            entity_id=str(did),
                            workspace_id=str(ws_by_defect.get(did)) if ws_by_defect.get(did) else None,
                            kind="history_mismatch",
                            details={
                                "primary_transitions": len(expected),
                                "analytics_transitions": len(actual),
                                "has_extra_or_duplicate": has_duplicates,
                            },
                        )
                    )

            last_id = defect_rows[-1]["id"]
            if len(defect_rows) < take:
                break
            if remaining_scan_budget - scanned <= 0:
                return True, scanned, mismatches

        # Detect history rows belonging to defects that no longer exist in primary
        async with self._db_manager.session_factory() as a_session:
            stmt = select(DefectStatusHistory.defect_id, DefectStatusHistory.workspace_id, func.count())
            if workspace_id is not None:
                stmt = stmt.where(DefectStatusHistory.workspace_id == workspace_id)
            orphan_hist_groups = (
                await a_session.execute(
                    stmt.group_by(DefectStatusHistory.defect_id, DefectStatusHistory.workspace_id)
                )
            ).all()
        for did, ws_id, cnt in orphan_hist_groups:
            if did not in seen_defect_ids:
                if len(discrepancies) >= max_mismatches:
                    return True, scanned, mismatches
                mismatches += 1
                discrepancies.append(
                    ReconciliationDiscrepancy(
                        entity_type="defect_history",
                        entity_id=str(did),
                        workspace_id=str(ws_id),
                        kind="orphaned_projection",
                        details={"analytics_transitions": int(cnt), "primary_transitions": 0},
                    )
                )

        return False, scanned, mismatches

    async def _record_run(
        self,
        *,
        run_id: UUID,
        workspace_id: UUID | None,
        status: str,
        total_discrepancies: int,
        started_at: Any,
        error: str | None,
    ) -> None:
        async with self._db_manager.session_factory() as session:
            async with session.begin():
                session.add(
                    ReconciliationRun(
                        id=run_id,
                        workspace_id=workspace_id,
                        status=status,
                        total_discrepancies=total_discrepancies,
                        started_at=started_at,
                        completed_at=utcnow(),
                        last_error=error,
                    )
                )
