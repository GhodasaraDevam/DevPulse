"""initial analytics schema

Revision ID: 0001_initial
Revises:
Create Date: 2026-12-06 00:00:00.000000

"""
from typing import Sequence, Union

from alembic import op
import sqlalchemy as sa

revision: str = "0001_initial"
down_revision: Union[str, Sequence[str], None] = None
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None

SCHEMA = "analytics"


def upgrade() -> None:
    op.create_table(
        "processed_events",
        sa.Column("event_id", sa.Uuid(as_uuid=True), primary_key=True),
        sa.Column("event_type", sa.String(length=100), nullable=False),
        sa.Column("aggregate_type", sa.String(length=64), nullable=False),
        sa.Column("aggregate_id", sa.Uuid(as_uuid=True), nullable=False),
        sa.Column("event_version", sa.Integer(), nullable=False, server_default="1"),
        sa.Column("occurred_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("processed_at", sa.DateTime(timezone=True), nullable=False),
        schema=SCHEMA,
    )

    op.create_table(
        "workspaces",
        sa.Column("workspace_id", sa.Uuid(as_uuid=True), primary_key=True),
        sa.Column("name", sa.String(length=255), nullable=True),
        sa.Column("slug", sa.String(length=255), nullable=True),
        sa.Column("is_deleted", sa.Boolean(), nullable=False, server_default=sa.false()),
        sa.Column("deleted_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column("last_event_at", sa.DateTime(timezone=True), nullable=False),
        schema=SCHEMA,
    )

    op.create_table(
        "projects",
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
    op.create_index("ix_analytics_projects_workspace_id", "projects", ["workspace_id"], schema=SCHEMA)

    op.create_table(
        "issues",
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
    op.create_index("ix_analytics_issues_workspace_id", "issues", ["workspace_id"], schema=SCHEMA)
    op.create_index("ix_analytics_issues_project_id", "issues", ["project_id"], schema=SCHEMA)
    op.create_index("ix_analytics_issues_assignee_id", "issues", ["assignee_id"], schema=SCHEMA)
    op.create_index(
        "ix_analytics_issues_ws_proj", "issues", ["workspace_id", "project_id"], schema=SCHEMA
    )

    op.create_table(
        "issue_status_history",
        sa.Column("id", sa.Integer(), primary_key=True, autoincrement=True),
        sa.Column("event_id", sa.Uuid(as_uuid=True), nullable=False, unique=True),
        sa.Column("issue_id", sa.Uuid(as_uuid=True), nullable=False),
        sa.Column("workspace_id", sa.Uuid(as_uuid=True), nullable=False),
        sa.Column("project_id", sa.Uuid(as_uuid=True), nullable=False),
        sa.Column("from_status", sa.String(length=64), nullable=True),
        sa.Column("to_status", sa.String(length=64), nullable=False),
        sa.Column("changed_by_user_id", sa.Uuid(as_uuid=True), nullable=True),
        sa.Column("occurred_at", sa.DateTime(timezone=True), nullable=False),
        schema=SCHEMA,
    )
    op.create_index(
        "ix_analytics_status_hist_issue_id", "issue_status_history", ["issue_id"], schema=SCHEMA
    )
    op.create_index(
        "ix_analytics_status_hist_ws_id", "issue_status_history", ["workspace_id"], schema=SCHEMA
    )
    op.create_index(
        "ix_analytics_status_hist_proj_id", "issue_status_history", ["project_id"], schema=SCHEMA
    )
    op.create_index(
        "ix_analytics_status_hist_issue_time",
        "issue_status_history",
        ["issue_id", "occurred_at"],
        schema=SCHEMA,
    )

    op.create_table(
        "issue_assignee_history",
        sa.Column("id", sa.Integer(), primary_key=True, autoincrement=True),
        sa.Column("event_id", sa.Uuid(as_uuid=True), nullable=False, unique=True),
        sa.Column("issue_id", sa.Uuid(as_uuid=True), nullable=False),
        sa.Column("workspace_id", sa.Uuid(as_uuid=True), nullable=False),
        sa.Column("project_id", sa.Uuid(as_uuid=True), nullable=False),
        sa.Column("from_assignee_id", sa.Uuid(as_uuid=True), nullable=True),
        sa.Column("to_assignee_id", sa.Uuid(as_uuid=True), nullable=True),
        sa.Column("changed_by_user_id", sa.Uuid(as_uuid=True), nullable=True),
        sa.Column("occurred_at", sa.DateTime(timezone=True), nullable=False),
        schema=SCHEMA,
    )
    op.create_index(
        "ix_analytics_assignee_hist_issue_id",
        "issue_assignee_history",
        ["issue_id"],
        schema=SCHEMA,
    )
    op.create_index(
        "ix_analytics_assignee_hist_ws_id",
        "issue_assignee_history",
        ["workspace_id"],
        schema=SCHEMA,
    )
    op.create_index(
        "ix_analytics_assignee_hist_proj_id",
        "issue_assignee_history",
        ["project_id"],
        schema=SCHEMA,
    )
    op.create_index(
        "ix_analytics_assignee_hist_occurred_at",
        "issue_assignee_history",
        ["occurred_at"],
        schema=SCHEMA,
    )

    op.create_table(
        "sprints",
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
    op.create_index("ix_analytics_sprints_workspace_id", "sprints", ["workspace_id"], schema=SCHEMA)
    op.create_index("ix_analytics_sprints_project_id", "sprints", ["project_id"], schema=SCHEMA)

    op.create_table(
        "sprint_issues",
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
    op.create_index(
        "ix_analytics_sprint_issues_ws_id", "sprint_issues", ["workspace_id"], schema=SCHEMA
    )
    op.create_index(
        "ix_analytics_sprint_issues_proj_id", "sprint_issues", ["project_id"], schema=SCHEMA
    )

    op.create_table(
        "sprint_issue_history",
        sa.Column("id", sa.Integer(), primary_key=True, autoincrement=True),
        sa.Column("event_id", sa.Uuid(as_uuid=True), nullable=False, unique=True),
        sa.Column("sprint_id", sa.Uuid(as_uuid=True), nullable=False),
        sa.Column("issue_id", sa.Uuid(as_uuid=True), nullable=False),
        sa.Column("workspace_id", sa.Uuid(as_uuid=True), nullable=False),
        sa.Column("project_id", sa.Uuid(as_uuid=True), nullable=False),
        sa.Column("action", sa.String(length=32), nullable=False),
        sa.Column("actor_user_id", sa.Uuid(as_uuid=True), nullable=True),
        sa.Column("occurred_at", sa.DateTime(timezone=True), nullable=False),
        schema=SCHEMA,
    )
    op.create_index(
        "ix_analytics_sprint_issue_hist_sprint_id",
        "sprint_issue_history",
        ["sprint_id"],
        schema=SCHEMA,
    )
    op.create_index(
        "ix_analytics_sprint_issue_hist_issue_id",
        "sprint_issue_history",
        ["issue_id"],
        schema=SCHEMA,
    )
    op.create_index(
        "ix_analytics_sprint_issue_hist_ws_id",
        "sprint_issue_history",
        ["workspace_id"],
        schema=SCHEMA,
    )
    op.create_index(
        "ix_analytics_sprint_issue_hist_proj_id",
        "sprint_issue_history",
        ["project_id"],
        schema=SCHEMA,
    )
    op.create_index(
        "ix_analytics_sprint_issue_hist_occurred_at",
        "sprint_issue_history",
        ["occurred_at"],
        schema=SCHEMA,
    )


def downgrade() -> None:
    op.drop_table("sprint_issue_history", schema=SCHEMA)
    op.drop_table("sprint_issues", schema=SCHEMA)
    op.drop_table("sprints", schema=SCHEMA)
    op.drop_table("issue_assignee_history", schema=SCHEMA)
    op.drop_table("issue_status_history", schema=SCHEMA)
    op.drop_table("issues", schema=SCHEMA)
    op.drop_table("projects", schema=SCHEMA)
    op.drop_table("workspaces", schema=SCHEMA)
    op.drop_table("processed_events", schema=SCHEMA)
