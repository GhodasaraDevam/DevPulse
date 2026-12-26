"""add qa defect projections and status history

Revision ID: 0004_qa_defect_projections
Revises: 0003_ordering_handoff
Create Date: 2026-12-26 14:25:00.000000

"""
from typing import Sequence, Union

from alembic import op
import sqlalchemy as sa

revision: str = "0004_qa_defect_projections"
down_revision: Union[str, Sequence[str], None] = "0003_ordering_handoff"
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None

SCHEMA = "analytics"


def upgrade() -> None:
    op.create_table(
        "defects",
        sa.Column("defect_id", sa.Uuid(), primary_key=True, nullable=False),
        sa.Column("workspace_id", sa.Uuid(), nullable=False),
        sa.Column("project_id", sa.Uuid(), nullable=False),
        sa.Column("defect_key", sa.String(64), nullable=True),
        sa.Column("status", sa.String(64), nullable=True),
        sa.Column("severity", sa.String(32), nullable=True),
        sa.Column("priority", sa.String(32), nullable=True),
        sa.Column("resolution_type", sa.String(32), nullable=True),
        sa.Column("reopen_count", sa.Integer(), nullable=False, server_default="0"),
        sa.Column("assignee_id", sa.Uuid(), nullable=True),
        sa.Column("qa_owner_id", sa.Uuid(), nullable=True),
        sa.Column("is_archived", sa.Boolean(), nullable=False, server_default=sa.false()),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column("resolved_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column("verified_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column("closed_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column("status_updated_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column("last_event_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("last_event_sequence", sa.BigInteger(), nullable=True),
        sa.Column("status_updated_sequence", sa.BigInteger(), nullable=True),
        schema=SCHEMA,
    )
    op.create_index("ix_analytics_defects_ws_proj", "defects", ["workspace_id", "project_id"], schema=SCHEMA)
    op.create_index("ix_analytics_defects_ws_status", "defects", ["workspace_id", "status"], schema=SCHEMA)
    op.create_index("ix_analytics_defects_ws_severity", "defects", ["workspace_id", "severity"], schema=SCHEMA)
    op.create_index("ix_analytics_defects_ws_qa_owner", "defects", ["workspace_id", "qa_owner_id"], schema=SCHEMA)
    op.create_index("ix_analytics_defects_ws_assignee", "defects", ["workspace_id", "assignee_id"], schema=SCHEMA)

    op.create_table(
        "defect_status_history",
        sa.Column("id", sa.Integer(), primary_key=True, autoincrement=True, nullable=False),
        sa.Column("event_id", sa.Uuid(), nullable=False, unique=True),
        sa.Column("defect_id", sa.Uuid(), nullable=False),
        sa.Column("workspace_id", sa.Uuid(), nullable=False),
        sa.Column("project_id", sa.Uuid(), nullable=False),
        sa.Column("from_status", sa.String(64), nullable=True),
        sa.Column("to_status", sa.String(64), nullable=False),
        sa.Column("resolution_type", sa.String(32), nullable=True),
        sa.Column("changed_by_user_id", sa.Uuid(), nullable=True),
        sa.Column("actor_qa_role", sa.String(32), nullable=True),
        sa.Column("occurred_at", sa.DateTime(timezone=True), nullable=False),
        schema=SCHEMA,
    )
    op.create_index(
        "ix_analytics_defect_hist_defect_time",
        "defect_status_history",
        ["defect_id", "occurred_at"],
        schema=SCHEMA,
    )
    op.create_index(
        "ix_analytics_defect_hist_ws_time",
        "defect_status_history",
        ["workspace_id", "occurred_at"],
        schema=SCHEMA,
    )


def downgrade() -> None:
    op.drop_index("ix_analytics_defect_hist_ws_time", table_name="defect_status_history", schema=SCHEMA)
    op.drop_index("ix_analytics_defect_hist_defect_time", table_name="defect_status_history", schema=SCHEMA)
    op.drop_table("defect_status_history", schema=SCHEMA)

    op.drop_index("ix_analytics_defects_ws_assignee", table_name="defects", schema=SCHEMA)
    op.drop_index("ix_analytics_defects_ws_qa_owner", table_name="defects", schema=SCHEMA)
    op.drop_index("ix_analytics_defects_ws_severity", table_name="defects", schema=SCHEMA)
    op.drop_index("ix_analytics_defects_ws_status", table_name="defects", schema=SCHEMA)
    op.drop_index("ix_analytics_defects_ws_proj", table_name="defects", schema=SCHEMA)
    op.drop_table("defects", schema=SCHEMA)
