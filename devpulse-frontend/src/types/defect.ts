import type { IssueLabelResponse } from './issue'

export type DefectStatus =
  | 'NEW'
  | 'TRIAGED'
  | 'IN_PROGRESS'
  | 'PENDING_QA_REVIEW'
  | 'RESOLVED'
  | 'VERIFIED'
  | 'CLOSED'
  | 'REOPENED'
  | 'NOT_A_BUG'
  | 'DUPLICATE'
  | 'DEFERRED'
  | 'CANNOT_REPRODUCE'

export type DefectSeverity = 'BLOCKER' | 'CRITICAL' | 'MAJOR' | 'MINOR' | 'TRIVIAL'
export type DefectPriority = 'CRITICAL' | 'HIGH' | 'MEDIUM' | 'LOW'
export type DefectEnvironment = 'DEV' | 'QA' | 'STAGING' | 'UAT' | 'PROD'
export type DefectResolutionType =
  | 'FIXED'
  | 'NOT_A_BUG'
  | 'DUPLICATE'
  | 'DEFERRED'
  | 'CANNOT_REPRODUCE'
export type DefectProposedResolutionType = 'NOT_A_BUG' | 'CANNOT_REPRODUCE'
export type DefectLinkType = 'DUPLICATE_OF' | 'REGRESSION_OF' | 'RELATED_TO' | 'BLOCKS'
export type EvidenceCategory =
  | 'REPRO_EVIDENCE'
  | 'FIX_EVIDENCE'
  | 'VERIFICATION_EVIDENCE'
  | 'LOG_FILE'
  | 'OTHER'

export type DefectActivityType =
  | 'DEFECT_CREATED'
  | 'DEFECT_UPDATED'
  | 'STATUS_CHANGED'
  | 'SEVERITY_CHANGED'
  | 'PRIORITY_CHANGED'
  | 'ASSIGNEE_CHANGED'
  | 'QA_OWNER_CHANGED'
  | 'DUE_DATE_CHANGED'
  | 'REVIEW_REQUESTED'
  | 'REVIEW_CONFIRMED'
  | 'REVIEW_REJECTED'
  | 'DEFECT_RESOLVED'
  | 'DEFECT_VERIFIED'
  | 'DEFECT_CLOSED'
  | 'DEFECT_REOPENED'
  | 'DEFECT_LINKED'
  | 'DEFECT_UNLINKED'
  | 'LINKED_ISSUE_CHANGED'
  | 'LABEL_ADDED'
  | 'LABEL_REMOVED'
  | 'COMMENT_ADDED'
  | 'COMMENT_UPDATED'
  | 'COMMENT_DELETED'
  | 'ATTACHMENT_ADDED'
  | 'ATTACHMENT_DELETED'
  | 'DEFECT_ARCHIVED'
  | 'DEFECT_RESTORED'

export type DefectBulkActionType =
  | 'ASSIGN_DEVELOPER'
  | 'ASSIGN_QA_OWNER'
  | 'SET_PRIORITY'
  | 'SET_SEVERITY'
  | 'DEFER'
  | 'VERIFY'
  | 'CLOSE'

export interface DefectResponse {
  id: string
  workspaceId: string
  projectId: string
  defectKey: string
  title: string
  description: string | null
  module: string | null
  environment: DefectEnvironment | null
  environmentDetails: string | null
  foundInBuild: string
  fixedInBuild: string | null
  stepsToReproduce: string
  expectedResult: string
  actualResult: string
  severity: DefectSeverity
  priority: DefectPriority
  status: DefectStatus
  resolutionType: DefectResolutionType | null
  proposedResolutionType: DefectProposedResolutionType | null
  resolutionNotes: string | null
  reopenReason: string | null
  reopenCount: number
  reporterId: string | null
  reporterNameSnapshot: string
  assigneeId: string | null
  qaOwnerId: string | null
  lastResolvedById: string | null
  lastResolvedByNameSnapshot: string | null
  proposedResolutionById: string | null
  verifiedById: string | null
  verifiedByNameSnapshot: string | null
  closedById: string | null
  closedByNameSnapshot: string | null
  duplicateOfDefectId: string | null
  duplicateOfDefectKey: string | null
  linkedIssueId: string | null
  linkedIssueKey: string | null
  dueDate: string | null
  archived: boolean
  archivedAt: string | null
  archivedById: string | null
  archiveReason: string | null
  triagedAt: string | null
  startedAt: string | null
  reviewRequestedAt: string | null
  resolvedAt: string | null
  verifiedAt: string | null
  closedAt: string | null
  reopenedAt: string | null
  version: number
  labels: IssueLabelResponse[]
  createdAt: string
  updatedAt: string
}

export interface DefectPageResponse {
  content: DefectResponse[]
  page: number
  size: number
  totalElements: number
  totalPages: number
  first: boolean
  last: boolean
}

export interface DefectListParams {
  projectIds?: string[]
  statuses?: DefectStatus[]
  severities?: DefectSeverity[]
  priorities?: DefectPriority[]
  environments?: DefectEnvironment[]
  resolutionTypes?: DefectResolutionType[]
  modules?: string[]
  labelIds?: string[]
  reporterId?: string
  assigneeId?: string
  qaOwnerId?: string
  unassigned?: boolean
  foundInBuild?: string
  fixedInBuild?: string
  isReopened?: boolean
  includeArchived?: boolean
  createdFrom?: string
  createdTo?: string
  dueBefore?: string
  search?: string
  page?: number
  size?: number
  sort?: string
}

export interface CreateDefectRequest {
  title: string
  description?: string
  module?: string
  environment?: DefectEnvironment
  environmentDetails?: string
  foundInBuild: string
  stepsToReproduce: string
  expectedResult: string
  actualResult: string
  severity: DefectSeverity
  priority: DefectPriority
  linkedIssueId?: string
  dueDate?: string
  labelIds?: string[]
}

export interface UpdateDefectRequest {
  version: number
  title?: string
  description?: string
  module?: string
  environment?: DefectEnvironment
  environmentDetails?: string
  foundInBuild?: string
  stepsToReproduce?: string
  expectedResult?: string
  actualResult?: string
  severity?: DefectSeverity
  priority?: DefectPriority
  linkedIssueId?: string
  clearLinkedIssue?: boolean
  dueDate?: string
  labelIds?: string[]
}

export interface DefectTransitionRequest {
  version: number
  targetStatus: DefectStatus
  reason?: string
  resolutionNotes?: string
  fixedInBuild?: string
  proposedResolutionType?: DefectProposedResolutionType
  duplicateOfDefectId?: string
  assigneeId?: string
  qaOwnerId?: string
}

export interface AssignDefectRequest {
  version: number
  assigneeId?: string
  clearAssignee?: boolean
  qaOwnerId?: string
  clearQaOwner?: boolean
}

export interface ArchiveDefectRequest {
  version: number
  reason?: string
}

export interface DefectLinkResponse {
  id: string
  sourceDefectId: string
  sourceDefectKey: string
  targetDefectId: string
  targetDefectKey: string
  linkType: DefectLinkType
  createdById: string | null
  createdByNameSnapshot: string
  createdAt: string
}

export interface CreateDefectLinkRequest {
  targetDefectId: string
  linkType: DefectLinkType
}

export interface DefectCommentResponse {
  id: string
  defectId: string
  authorId: string | null
  authorNameSnapshot: string
  content: string
  internal: boolean
  createdAt: string
  updatedAt: string
}

export interface DefectCommentPageResponse {
  content: DefectCommentResponse[]
  page: number
  size: number
  totalElements: number
  totalPages: number
  first: boolean
  last: boolean
}

export interface DefectAttachmentResponse {
  id: string
  defectId: string
  uploadedById: string | null
  uploadedByNameSnapshot: string
  originalFilename: string
  contentType: string
  fileSize: number
  checksumSha256: string
  evidenceCategory: EvidenceCategory
  createdAt: string
}

export interface DefectAttachmentPageResponse {
  content: DefectAttachmentResponse[]
  page: number
  size: number
  totalElements: number
  totalPages: number
  first: boolean
  last: boolean
}

export interface DefectActivityResponse {
  id: string
  defectId: string
  actorId: string | null
  actorNameSnapshot: string
  actorRoleSnapshot: string
  activityType: DefectActivityType
  fieldName: string | null
  previousValue: Record<string, unknown>
  newValue: Record<string, unknown>
  reason: string | null
  description: string
  metadata: Record<string, unknown>
  requestId: string | null
  createdAt: string
}

export interface DefectActivityPageResponse {
  content: DefectActivityResponse[]
  page: number
  size: number
  totalElements: number
  totalPages: number
  first: boolean
  last: boolean
}

export interface DefectBulkActionRequest {
  action: DefectBulkActionType
  items: { defectId: string; version: number }[]
  assigneeId?: string
  qaOwnerId?: string
  priority?: DefectPriority
  severity?: DefectSeverity
  resolutionNotes?: string
  reason?: string
}

export interface DefectBulkItemResult {
  defectId: string
  status: 'SUCCESS' | 'FAILED'
  errorCode: string | null
  message: string | null
  newVersion: number | null
}

export interface DefectBulkActionResponse {
  total: number
  succeeded: number
  failed: number
  results: DefectBulkItemResult[]
}
