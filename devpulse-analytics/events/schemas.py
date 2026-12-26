from datetime import date, datetime, timezone
from typing import Any
from uuid import UUID

from pydantic import BaseModel, ConfigDict, Field, field_validator


def normalize_utc(dt: datetime) -> datetime:
    if dt.tzinfo is None:
        return dt.replace(tzinfo=timezone.utc)
    return dt.astimezone(timezone.utc)


class DomainEventEnvelope(BaseModel):
    model_config = ConfigDict(extra="ignore")

    eventId: UUID
    eventType: str = Field(min_length=1, max_length=100)
    eventVersion: int = Field(default=1, ge=1)
    aggregateType: str = Field(min_length=1, max_length=64)
    aggregateId: UUID
    aggregateSequence: int | None = Field(default=None, ge=1)
    occurredAt: datetime
    payload: dict[str, Any] = Field(default_factory=dict)

    @field_validator("occurredAt")
    @classmethod
    def _ensure_utc(cls, value: datetime) -> datetime:
        return normalize_utc(value)


class WorkspaceLifecyclePayload(BaseModel):
    model_config = ConfigDict(extra="ignore")

    workspaceId: UUID
    name: str | None = None
    slug: str | None = None


class ProjectCreatedPayload(BaseModel):
    model_config = ConfigDict(extra="ignore")

    projectId: UUID
    workspaceId: UUID
    name: str | None = None
    projectKey: str | None = None
    status: str | None = None


class ProjectUpdatedPayload(BaseModel):
    model_config = ConfigDict(extra="ignore")

    projectId: UUID
    workspaceId: UUID
    name: str | None = None
    projectKey: str | None = None


class ProjectStatusChangedPayload(BaseModel):
    model_config = ConfigDict(extra="ignore")

    projectId: UUID
    workspaceId: UUID
    projectKey: str | None = None
    fromStatus: str | None = None
    toStatus: str


class ProjectDeletedPayload(BaseModel):
    model_config = ConfigDict(extra="ignore")

    projectId: UUID
    workspaceId: UUID
    projectKey: str | None = None
    name: str | None = None


class IssueCreatedPayload(BaseModel):
    model_config = ConfigDict(extra="ignore")

    issueId: UUID
    workspaceId: UUID
    projectId: UUID
    issueKey: str | None = None
    title: str | None = None
    issueType: str | None = None
    status: str
    priority: str | None = None
    reporterId: UUID | None = None
    assigneeId: UUID | None = None


class IssueUpdatedPayload(BaseModel):
    model_config = ConfigDict(extra="ignore")

    issueId: UUID
    workspaceId: UUID
    projectId: UUID
    issueKey: str | None = None
    title: str | None = None


class IssueStatusChangedPayload(BaseModel):
    model_config = ConfigDict(extra="ignore")

    issueId: UUID
    workspaceId: UUID
    projectId: UUID
    issueKey: str | None = None
    fromStatus: str | None = None
    toStatus: str
    changedByUserId: UUID | None = None


class IssuePriorityChangedPayload(BaseModel):
    model_config = ConfigDict(extra="ignore")

    issueId: UUID
    workspaceId: UUID
    projectId: UUID
    issueKey: str | None = None
    fromPriority: str | None = None
    toPriority: str
    changedByUserId: UUID | None = None


class IssueAssigneeChangedPayload(BaseModel):
    model_config = ConfigDict(extra="ignore")

    issueId: UUID
    workspaceId: UUID
    projectId: UUID
    issueKey: str | None = None
    fromAssigneeId: UUID | None = None
    toAssigneeId: UUID | None = None
    changedByUserId: UUID | None = None


class IssueDeletedPayload(BaseModel):
    model_config = ConfigDict(extra="ignore")

    issueId: UUID
    workspaceId: UUID
    projectId: UUID
    issueKey: str | None = None
    title: str | None = None


class SprintCreatedPayload(BaseModel):
    model_config = ConfigDict(extra="ignore")

    sprintId: UUID
    workspaceId: UUID
    projectId: UUID
    name: str | None = None
    status: str | None = None
    startDate: date | None = None
    endDate: date | None = None


class SprintUpdatedPayload(BaseModel):
    model_config = ConfigDict(extra="ignore")

    sprintId: UUID
    workspaceId: UUID
    projectId: UUID
    name: str | None = None
    startDate: date | None = None
    endDate: date | None = None


class SprintLifecyclePayload(BaseModel):
    model_config = ConfigDict(extra="ignore")

    sprintId: UUID
    workspaceId: UUID
    projectId: UUID
    name: str | None = None


class SprintIssuePayload(BaseModel):
    model_config = ConfigDict(extra="ignore")

    sprintId: UUID
    issueId: UUID
    projectId: UUID
    workspaceId: UUID
    issueKey: str | None = None
    assignedByUserId: UUID | None = None
    removedByUserId: UUID | None = None


class DefectEventPayload(BaseModel):
    model_config = ConfigDict(extra="ignore")

    defectId: UUID
    workspaceId: UUID
    projectId: UUID
    defectKey: str | None = None
    status: str | None = None
    severity: str | None = None
    priority: str | None = None
    resolutionType: str | None = None
    assigneeId: UUID | None = None
    qaOwnerId: UUID | None = None
    fromStatus: str | None = None
    toStatus: str | None = None
    fromAssigneeId: str | None = None
    toAssigneeId: str | None = None
    fromQaOwnerId: str | None = None
    toQaOwnerId: str | None = None
    archived: bool | None = None
    reopenCount: int | None = None
    changedByUserId: UUID | None = None
    actorQaRole: str | None = None


EVENT_PAYLOAD_MODELS: dict[str, type[BaseModel]] = {
    "WORKSPACE_CREATED": WorkspaceLifecyclePayload,
    "WORKSPACE_UPDATED": WorkspaceLifecyclePayload,
    "WORKSPACE_DELETED": WorkspaceLifecyclePayload,
    "PROJECT_CREATED": ProjectCreatedPayload,
    "PROJECT_UPDATED": ProjectUpdatedPayload,
    "PROJECT_STATUS_CHANGED": ProjectStatusChangedPayload,
    "PROJECT_DELETED": ProjectDeletedPayload,
    "ISSUE_CREATED": IssueCreatedPayload,
    "ISSUE_UPDATED": IssueUpdatedPayload,
    "ISSUE_STATUS_CHANGED": IssueStatusChangedPayload,
    "ISSUE_PRIORITY_CHANGED": IssuePriorityChangedPayload,
    "ISSUE_ASSIGNEE_CHANGED": IssueAssigneeChangedPayload,
    "ISSUE_DELETED": IssueDeletedPayload,
    "SPRINT_CREATED": SprintCreatedPayload,
    "SPRINT_UPDATED": SprintUpdatedPayload,
    "SPRINT_STARTED": SprintLifecyclePayload,
    "SPRINT_COMPLETED": SprintLifecyclePayload,
    "SPRINT_DELETED": SprintLifecyclePayload,
    "SPRINT_ISSUE_ASSIGNED": SprintIssuePayload,
    "SPRINT_ISSUE_REMOVED": SprintIssuePayload,
    "DEFECT_CREATED": DefectEventPayload,
    "DEFECT_UPDATED": DefectEventPayload,
    "DEFECT_STATUS_CHANGED": DefectEventPayload,
    "DEFECT_ASSIGNEE_CHANGED": DefectEventPayload,
    "DEFECT_QA_OWNER_CHANGED": DefectEventPayload,
    "DEFECT_DUPLICATED": DefectEventPayload,
    "DEFECT_ARCHIVED": DefectEventPayload,
    "DEFECT_RESTORED": DefectEventPayload,
}

SUPPORTED_EVENT_TYPES: frozenset[str] = frozenset(EVENT_PAYLOAD_MODELS.keys())
SUPPORTED_EVENT_VERSIONS: frozenset[int] = frozenset({1})
