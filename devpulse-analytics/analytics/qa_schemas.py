from datetime import date, datetime
from uuid import UUID

from pydantic import BaseModel, Field


class DefectResolutionTimeStats(BaseModel):
    resolved_count: int
    average_hours: float | None = None
    median_hours: float | None = None
    min_hours: float | None = None
    max_hours: float | None = None


class DefectTrendPoint(BaseModel):
    date: date
    created_count: int
    resolved_count: int
    closed_count: int


class QaOwnerWorkloadItem(BaseModel):
    qa_owner_id: UUID | None = None
    total_defects: int
    open_defects: int
    pending_qa_review: int
    awaiting_verification: int


class QaDefectSummaryResponse(BaseModel):
    workspace_id: UUID
    project_id: UUID | None = None
    as_of: datetime
    total_defects: int
    open_defects: int
    resolved_or_closed_defects: int
    by_status: dict[str, int] = Field(default_factory=dict)
    by_severity: dict[str, int] = Field(default_factory=dict)
    by_priority: dict[str, int] = Field(default_factory=dict)
    aging_buckets: dict[str, int] = Field(default_factory=dict)
    reopened_defects_count: int
    total_reopen_events: int
    reopen_rate: float
    resolution_time: DefectResolutionTimeStats
    verification_backlog_count: int
    pending_qa_review_count: int


class QaDefectTrendsResponse(BaseModel):
    workspace_id: UUID
    project_id: UUID | None = None
    start_date: date
    end_date: date
    total_created: int
    total_resolved: int
    total_closed: int
    points: list[DefectTrendPoint] = Field(default_factory=list)


class QaWorkloadResponse(BaseModel):
    workspace_id: UUID
    project_id: UUID | None = None
    total_verification_backlog: int
    total_pending_qa_review: int
    unassigned_qa_count: int
    members: list[QaOwnerWorkloadItem] = Field(default_factory=list)
