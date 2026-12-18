"""add rebuild runs, reconciliation runs, and staging projection tables

Revision ID: 0002_rebuild_reconcile
Revises: 0001_initial
Create Date: 2026-12-13 22:50:00.000000

"""
from typing import Sequence, Union

from alembic import op
import sqlalchemy as sa

revision: str = "0002_rebuild_reconcile"
down_revision: Union[str, Sequence[str], None] = "0001_initial"
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None

SCHEMA = "analytics"


def upgrade() -> None:
    op.create_table(
        "rebuild_runs",
        sa.Column("id", sa.Uuid(as_uuid=True), primary_key=True),
        sa.Column("status", sa.String(length=20), nullable=False, server_default="RUNNING"),
        sa.Column("workspace_id", sa.Uuid(as_uuid=True), nullable=True),
        sa.Column("triggered_by", sa.String(length=100), nullable=True),
        sa.Column("batch_size", sa.Integer(), nullable=False, server_default="500"),
        sa.Column("watermark_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column("started_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("completed_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column("updated_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("workspaces_processed", sa.Integer(), nullable=False, server_default="0"),
        sa.Column("projects_processed", sa.Integer(), nullable=False, server_default="0"),
        sa.Column("issues_processed", sa.Integer(), nullable=False, server_default="0"),
        sa.Column("sprints_processed", sa.Integer(), nullable=False, server_default="0"),
        sa.Column("sprint_issues_processed", sa.Integer(), nullable=False, server_default="0"),
        sa.Column("last_error", sa.String(length=2000), nullable=True),
        schema=SCHEMA,
    )
    op.create_index("ix_analytics_rebuild_runs_workspace_id", "rebuild_runs", ["workspace_id"], schema=SCHEMA)
    op.create_index(
        "uq_analytics_rebuild_single_running",
        "rebuild_runs",
        ["status"],
        unique=True,
        schema=SCHEMA,
        postgresql_where=sa.text("status = 'RUNNING'"),
        sqlite_where=sa.text("status = 'RUNNING'"),
    )

    op.create_table(
        "reconciliation_runs",
        sa.Column("id", sa.Uuid(as_uuid=True), primary_key=True),
        sa.Column("workspace_id", sa.Uuid(as_uuid=True), nullable=True),
        sa.Column("status", sa.String(length=20), nullable=False),
        sa.Column("total_discrepancies", sa.Integer(), nullable=False, server_default="0"),
        sa.Column("started_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("completed_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column("last_error", sa.String(length=2000), nullable=True),
        schema=SCHEMA,
    )
    op.create_index("ix_analytics_reconciliation_runs_ws_id", "reconciliation_runs", ["workspace_id"], schema=SCHEMA)

    op.create_table(
        "staging_workspaces",
        sa.Column("rebuild_run_id", sa.Uuid(as_uuid=True), primary_key=True),
        sa.Column("workspace_id", sa.Uuid(as_uuid=True), primary_key=True),
        sa.Column("name", sa.String(length=255), nullable=True),
        sa.Column("slug", sa.String(length=255), nullable=True),
        sa.Column("is_deleted", sa.Boolean(), nullable=False, server_default=sa.false()),
        sa.Column("deleted_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column("last_event_at", sa.DateTime(timezone=True), nullable=False),
        schema=SCHEMA,
    )

    op.create_table(
        "staging_projects",
        sa.Column("rebuild_run_id", sa.Uuid(as_uuid=True), primary_key=True),
        sa.Column("project_id", sa.Uuid(as_uuid=True), primary_key=True),
        sa.Column("workspace_id", sa.Uuid(as_uuid=True), nullable=False),
        sa.Column("name", sa.String(length=255), nullable=True),
        sa.Column("project_key", sa.String(length=64), nullable=True),
        sa.Column("status", sa.String(length=64), nullable=True),
        sa.Column("is_deleted", sa.Boolean(), nullable=False, server_default=sa.false()),
        sa.Column("deleted_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column("last_event_at", sa.DateTime(timezone=True), nullable=False),
        schema=SCHEMA,
    )
    op.create_index("ix_analytics_staging_projects_ws_id", "staging_projects", ["workspace_id"], schema=SCHEMA)

    op.create_table(
        "staging_issues",
        sa.Column("rebuild_run_id", sa.Uuid(as_uuid=True), primary_key=True),
        sa.Column("issue_id", sa.Uuid(as_uuid=True), primary_key=True),
        sa.Column("workspace_id", sa.Uuid(as_uuid=True), nullable=False),
        sa.Column("project_id", sa.Uuid(as_uuid=True), nullable=False),
        sa.Column("issue_key", sa.String(length=64), nullable=True),
        sa.Column("title", sa.String(length=500), nullable=True),
        sa.Column("issue_type", sa.String(length=64), nullable=True),
        sa.Column("status", sa.String(length=64), nullable=True),
        sa.Column("priority", sa.String(length=64), nullable=True),
        sa.Column("reporter_id", sa.Uuid(as_uuid=True), nullable=True),
        sa.Column("assignee_id", sa.Uuid(as_uuid=True), nullable=True),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column("status_updated_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column("priority_updated_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column("assignee_updated_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column("last_event_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("is_deleted", sa.Boolean(), nullable=False, server_default=sa.false()),
        sa.Column("deleted_at", sa.DateTime(timezone=True), nullable=True),
        schema=SCHEMA,
    )
    op.create_index("ix_analytics_staging_issues_ws_id", "staging_issues", ["workspace_id"], schema=SCHEMA)
    op.create_index("ix_analytics_staging_issues_proj_id", "staging_issues", ["project_id"], schema=SCHEMA)

    op.create_table(
        "staging_sprints",
        sa.Column("rebuild_run_id", sa.Uuid(as_uuid=True), primary_key=True),
        sa.Column("sprint_id", sa.Uuid(as_uuid=True), primary_key=True),
        sa.Column("workspace_id", sa.Uuid(as_uuid=True), nullable=False),
        sa.Column("project_id", sa.Uuid(as_uuid=True), nullable=False),
        sa.Column("name", sa.String(length=255), nullable=True),
        sa.Column("status", sa.String(length=64), nullable=True),
        sa.Column("start_date", sa.Date(), nullable=True),
        sa.Column("end_date", sa.Date(), nullable=True),
        sa.Column("started_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column("completed_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column("is_deleted", sa.Boolean(), nullable=False, server_default=sa.false()),
        sa.Column("deleted_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column("last_event_at", sa.DateTime(timezone=True), nullable=False),
        schema=SCHEMA,
    )
    op.create_index("ix_analytics_staging_sprints_ws_id", "staging_sprints", ["workspace_id"], schema=SCHEMA)
    op.create_index("ix_analytics_staging_sprints_proj_id", "staging_sprints", ["project_id"], schema=SCHEMA)

    op.create_table(
        "staging_sprint_issues",
        sa.Column("rebuild_run_id", sa.Uuid(as_uuid=True), primary_key=True),
        sa.Column("sprint_id", sa.Uuid(as_uuid=True), primary_key=True),
        sa.Column("issue_id", sa.Uuid(as_uuid=True), primary_key=True),
        sa.Column("workspace_id", sa.Uuid(as_uuid=True), nullable=False),
        sa.Column("project_id", sa.Uuid(as_uuid=True), nullable=False),
        sa.Column("assigned_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column("removed_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column("is_active", sa.Boolean(), nullable=False, server_default=sa.true()),
        sa.Column("last_event_at", sa.DateTime(timezone=True), nullable=False),
        schema=SCHEMA,
    )
    op.create_index("ix_analytics_staging_sprint_issues_ws_id", "staging_sprint_issues", ["workspace_id"], schema=SCHEMA)
    op.create_index("ix_analytics_staging_sprint_issues_proj_id", "staging_sprint_issues", ["project_id"], schema=SCHEMA)


def downgrade() -> None:
    op.drop_table("staging_sprint_issues", schema=SCHEMA)
    op.drop_table("staging_sprints", schema=SCHEMA)
    op.drop_table("staging_issues", schema=SCHEMA)
    op.drop_table("staging_projects", schema=SCHEMA)
    op.drop_table("staging_workspaces", schema=SCHEMA)
    op.drop_table("reconciliation_runs", schema=SCHEMA)
    op.drop_table("rebuild_runs", schema=SCHEMA)
