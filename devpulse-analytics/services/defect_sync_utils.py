from __future__ import annotations

import json
from typing import Any, Mapping
from uuid import UUID

from sqlalchemy import text
from sqlalchemy.ext.asyncio import AsyncSession


def as_uuid(val: Any) -> UUID | None:
    if val is None:
        return None
    if isinstance(val, UUID):
        return val
    return UUID(str(val))


def parse_json_object(val: Any) -> dict[str, Any]:
    """Safely parse a JSONB/dict/JSON-string column value into a dictionary."""
    if val is None:
        return {}
    if isinstance(val, dict):
        return val
    if isinstance(val, (bytes, bytearray)):
        val = val.decode("utf-8", errors="ignore")
    if isinstance(val, str):
        try:
            parsed = json.loads(val)
            return parsed if isinstance(parsed, dict) else {}
        except (ValueError, TypeError):
            return {}
    return {}


def extract_defect_status_transition(
    row: Mapping[str, Any],
) -> tuple[str | None, str, str | None] | None:
    """Extract (from_status, to_status, resolution_type) from a defect_activities row.

    Backend DefectService.transitionDefect writes field_name='status' with:
      - previous_value: {"status": "<FROM>"}
      - new_value: {"status": "<TO>"}
      - metadata: {"fromStatus": "...", "toStatus": "...", "resolutionType": "..."}
    Returns None if the activity does not contain a valid target status.
    """
    prev_obj = parse_json_object(row.get("previous_value"))
    new_obj = parse_json_object(row.get("new_value"))
    meta_obj = parse_json_object(row.get("metadata"))

    from_status = prev_obj.get("status") or meta_obj.get("fromStatus")
    to_status = new_obj.get("status") or meta_obj.get("toStatus")
    if not to_status or not str(to_status).strip():
        return None

    res_type = meta_obj.get("resolutionType")
    return (
        str(from_status).strip() if from_status is not None and str(from_status).strip() else None,
        str(to_status).strip(),
        str(res_type).strip() if res_type is not None and str(res_type).strip() else None,
    )


async def primary_table_exists(
    session: AsyncSession,
    is_pg: bool,
    schema: str,
    table_name: str,
) -> bool:
    """Check whether a table exists in the primary database without aborting PG transactions."""
    if is_pg:
        qualified = f'"{schema}"."{table_name}"'
        reg = await session.scalar(
            text("SELECT to_regclass(:qualified)"),
            {"qualified": qualified},
        )
        return reg is not None
    row = await session.scalar(
        text("SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = :name LIMIT 1"),
        {"name": table_name},
    )
    return row is not None
