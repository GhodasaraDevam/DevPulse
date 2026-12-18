"""add aggregate sequence ordering and snapshot handoff position

Revision ID: 0003_ordering_handoff
Revises: 0002_rebuild_reconcile
Create Date: 2026-12-16 22:30:00.000000

"""
from typing import Sequence, Union

from alembic import op
import sqlalchemy as sa

revision: str = "0003_ordering_handoff"
down_revision: Union[str, Sequence[str], None] = "0002_rebuild_reconcile"
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None

SCHEMA = "analytics"


def upgrade() -> None:
    op.add_column(
        "processed_events",
        sa.Column(
            "processed_seq",
            sa.BigInteger(),
            sa.Identity(always=False, start=1, increment=1),
            nullable=False,
        ),
        schema=SCHEMA,
    )
    op.add_column(
        "processed_events",
        sa.Column("aggregate_sequence", sa.BigInteger(), nullable=True),
        schema=SCHEMA,
    )
    op.create_index(
        "ix_analytics_processed_events_seq",
        "processed_events",
        ["processed_seq"],
        unique=True,
        schema=SCHEMA,
    )

    op.add_column(
        "rebuild_runs",
        sa.Column("snapshot_processed_seq", sa.BigInteger(), nullable=True),
        schema=SCHEMA,
    )

    for tbl in (
        "workspaces",
        "projects",
        "issues",
        "sprints",
        "sprint_issues",
        "staging_workspaces",
        "staging_projects",
        "staging_issues",
        "staging_sprints",
        "staging_sprint_issues",
    ):
        op.add_column(
            tbl,
            sa.Column("last_event_sequence", sa.BigInteger(), nullable=True),
            schema=SCHEMA,
        )

    for tbl in ("issues", "staging_issues"):
        op.add_column(
            tbl,
            sa.Column("status_updated_sequence", sa.BigInteger(), nullable=True),
            schema=SCHEMA,
        )
        op.add_column(
            tbl,
            sa.Column("priority_updated_sequence", sa.BigInteger(), nullable=True),
            schema=SCHEMA,
        )
        op.add_column(
            tbl,
            sa.Column("assignee_updated_sequence", sa.BigInteger(), nullable=True),
            schema=SCHEMA,
        )


def downgrade() -> None:
    for tbl in ("staging_issues", "issues"):
        op.drop_column(tbl, "assignee_updated_sequence", schema=SCHEMA)
        op.drop_column(tbl, "priority_updated_sequence", schema=SCHEMA)
        op.drop_column(tbl, "status_updated_sequence", schema=SCHEMA)

    for tbl in (
        "staging_sprint_issues",
        "staging_sprints",
        "staging_issues",
        "staging_projects",
        "staging_workspaces",
        "sprint_issues",
        "sprints",
        "issues",
        "projects",
        "workspaces",
    ):
        op.drop_column(tbl, "last_event_sequence", schema=SCHEMA)

    op.drop_column("rebuild_runs", "snapshot_processed_seq", schema=SCHEMA)
    op.drop_index("ix_analytics_processed_events_seq", table_name="processed_events", schema=SCHEMA)
    op.drop_column("processed_events", "aggregate_sequence", schema=SCHEMA)
    op.drop_column("processed_events", "processed_seq", schema=SCHEMA)
