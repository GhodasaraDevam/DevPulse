from datetime import date, datetime
from uuid import UUID

from pydantic import BaseModel, Field


class SprintVelocityItem(BaseModel):
    sprint_id: UUID
    sprint_name: str | None
    status: str | None
    start_date: date | None
    end_date: date | None
    total_assigned_issues: int
    completed_issues: int
    cancelled_issues: int
    incomplete_issues: int
    completion_rate: float


class VelocityResponse(BaseModel):
    workspace_id: UUID
    project_id: UUID
    unit: str = "issue_count"
    completed_sprint_count: int
    average_velocity: float
    sprints: list[SprintVelocityItem]
    limitations: list[str] = Field(default_factory=list)


class BurndownPoint(BaseModel):
    date: date
    ideal_remaining: float
    actual_remaining: int | None
    completed_count: int
    cancelled_count: int
    scope_count: int
    scope_added: int
    scope_removed: int
    incomplete_history_count: int
    is_future: bool


class BurndownResponse(BaseModel):
    workspace_id: UUID
    project_id: UUID
    sprint_id: UUID
    sprint_name: str | None
    sprint_status: str | None
    start_date: date | None
    end_date: date | None
    unit: str = "issue_count"
    has_incomplete_history: bool
    points: list[BurndownPoint]
    limitations: list[str] = Field(default_factory=list)


class ThroughputPoint(BaseModel):
    date: date
    completed_count: int


class ThroughputResponse(BaseModel):
    workspace_id: UUID
    project_id: UUID
    start_date: date
    end_date: date
    total_completed: int
    daily: list[ThroughputPoint]
    limitations: list[str] = Field(default_factory=list)


class IssueCycleTimeItem(BaseModel):
    issue_id: UUID
    issue_key: str | None
    title: str | None
    started_at: datetime
    completed_at: datetime
    cycle_time_hours: float


class CycleTimeResponse(BaseModel):
    workspace_id: UUID
    project_id: UUID
    start_date: date | None
    end_date: date | None
    completed_cycles_count: int
    excluded_incomplete_count: int
    average_hours: float | None
    median_hours: float | None
    p90_hours: float | None
    min_hours: float | None
    max_hours: float | None
    issues: list[IssueCycleTimeItem]
    limitations: list[str] = Field(default_factory=list)


class MemberWorkloadItem(BaseModel):
    assignee_id: UUID | None
    total_issues: int
    open_issues: int
    by_status: dict[str, int]
    by_priority: dict[str, int]


class WorkloadResponse(BaseModel):
    workspace_id: UUID
    project_id: UUID
    total_issues: int
    members: list[MemberWorkloadItem]
    unassigned: MemberWorkloadItem | None
    limitations: list[str] = Field(default_factory=list)


class BottleneckItem(BaseModel):
    issue_id: UUID
    issue_key: str | None
    title: str | None
    status: str
    priority: str | None
    assignee_id: UUID | None
    entered_status_at: datetime
    hours_in_status: float
    threshold_hours: float
    excess_hours: float
    reason: str


class BottleneckResponse(BaseModel):
    workspace_id: UUID
    project_id: UUID
    as_of: datetime
    flagged_count: int
    evaluated_count: int
    excluded_incomplete_count: int
    bottlenecks: list[BottleneckItem]
    limitations: list[str] = Field(default_factory=list)
