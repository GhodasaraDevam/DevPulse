export type IssueStatus =
  | 'BACKLOG'
  | 'TODO'
  | 'IN_PROGRESS'
  | 'IN_REVIEW'
  | 'DONE'
  | 'CANCELLED'

export type IssuePriority = 'LOW' | 'MEDIUM' | 'HIGH' | 'CRITICAL'

export type IssueType = 'BUG' | 'FEATURE' | 'TASK'

export interface IssueLabelResponse {
  id: string
  workspaceId: string
  name: string
  color: string | null
  createdAt: string
}

export interface IssueResponse {
  id: string
  workspaceId: string
  projectId: string
  issueKey: string
  title: string
  description: string | null
  issueType: IssueType
  status: IssueStatus
  priority: IssuePriority
  reporterId: string
  assigneeId: string | null
  dueDate: string | null
  labels: IssueLabelResponse[]
  createdAt: string
  updatedAt: string
}

export interface IssuePageResponse {
  content: IssueResponse[]
  page: number
  size: number
  totalElements: number
  totalPages: number
  first: boolean
  last: boolean
}

export interface IssueListParams {
  status?: IssueStatus
  priority?: IssuePriority
  issueType?: IssueType
  assigneeId?: string
  reporterId?: string
  labelId?: string
  search?: string
  page?: number
  size?: number
  sort?: string
}

export interface CreateIssueRequest {
  title: string
  description?: string
  issueType: IssueType
  priority: IssuePriority
  assigneeId?: string
  dueDate?: string
  labelIds?: string[]
}

export interface UpdateIssueRequest {
  title?: string
  description?: string
  issueType?: IssueType
  priority?: IssuePriority
  assigneeId?: string
  dueDate?: string
  labelIds?: string[]
}

export interface UpdateIssueStatusRequest {
  status: IssueStatus
}

export interface IssueCommentResponse {
  id: string
  issueId: string
  authorId: string
  authorName: string
  authorEmail: string
  content: string
  createdAt: string
  updatedAt: string
}

export interface IssueCommentPageResponse {
  content: IssueCommentResponse[]
  page: number
  size: number
  totalElements: number
  totalPages: number
  first: boolean
  last: boolean
}

export interface IssueCommentListParams {
  page?: number
  size?: number
}

export interface CreateIssueCommentRequest {
  content: string
}

export interface UpdateIssueCommentRequest {
  content: string
}

export type IssueActivityType =
  | 'ISSUE_CREATED'
  | 'ISSUE_UPDATED'
  | 'PRIORITY_CHANGED'
  | 'ASSIGNEE_CHANGED'
  | 'DUE_DATE_CHANGED'
  | 'STATUS_CHANGED'
  | 'LABEL_ADDED'
  | 'LABEL_REMOVED'
  | 'COMMENT_ADDED'
  | 'COMMENT_UPDATED'
  | 'COMMENT_DELETED'
  | 'SPRINT_ASSIGNED'
  | 'SPRINT_REMOVED'
  | 'ATTACHMENT_ADDED'
  | 'ATTACHMENT_DELETED'
  | 'GITHUB_COMMIT_LINKED'
  | 'GITHUB_PULL_REQUEST_OPENED'
  | 'GITHUB_PULL_REQUEST_UPDATED'
  | 'GITHUB_PULL_REQUEST_MERGED'

export interface IssueActivityResponse {
  id: string
  issueId: string
  actorId: string | null
  actorName: string
  activityType: IssueActivityType
  description: string
  metadata: Record<string, unknown>
  createdAt: string
}

export interface IssueActivityPageResponse {
  content: IssueActivityResponse[]
  page: number
  size: number
  totalElements: number
  totalPages: number
  first: boolean
  last: boolean
}

export interface IssueActivityListParams {
  activityType?: IssueActivityType
  actorId?: string
  page?: number
  size?: number
}

export interface IssueAttachmentResponse {
  id: string
  issueId: string
  originalFilename: string
  contentType: string
  fileSize: number
  checksumSha256: string
  uploadedBy: {
    id: string
    fullName: string
    email: string
  }
  createdAt: string
}

export interface IssueAttachmentPageResponse {
  content: IssueAttachmentResponse[]
  page: number
  size: number
  totalElements: number
  totalPages: number
  first: boolean
  last: boolean
}

export interface IssueAttachmentListParams {
  page?: number
  size?: number
}
