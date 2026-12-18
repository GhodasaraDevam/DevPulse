import type {
  CreateIssueRequest,
  IssuePriority,
  IssueResponse,
  IssueType,
  UpdateIssueRequest,
} from '@/types/issue'

export const ISSUE_TITLE_MIN_LENGTH = 2
export const ISSUE_TITLE_MAX_LENGTH = 200
export const ISSUE_DESCRIPTION_MAX_LENGTH = 10000

const ISO_DATE_REGEX = /^\d{4}-\d{2}-\d{2}$/

export interface CreateIssueFormValues {
  title: string
  description: string
  issueType: IssueType | ''
  priority: IssuePriority | ''
  assigneeId: string
  dueDate: string
}

export interface CreateIssueFieldErrors {
  title?: string
  description?: string
  issueType?: string
  priority?: string
  assigneeId?: string
  dueDate?: string
}

export function validateCreateIssueForm(values: CreateIssueFormValues): CreateIssueFieldErrors {
  const errors: CreateIssueFieldErrors = {}
  const trimmedTitle = values.title.trim()

  if (!trimmedTitle) {
    errors.title = 'Issue title is required'
  } else if (
    trimmedTitle.length < ISSUE_TITLE_MIN_LENGTH ||
    trimmedTitle.length > ISSUE_TITLE_MAX_LENGTH
  ) {
    errors.title = 'Issue title must be between 2 and 200 characters'
  }

  if (values.description.length > ISSUE_DESCRIPTION_MAX_LENGTH) {
    errors.description = 'Description must not exceed 10000 characters'
  }

  if (!values.issueType) {
    errors.issueType = 'Issue type is required'
  }

  if (!values.priority) {
    errors.priority = 'Issue priority is required'
  }

  if (values.dueDate.trim() && !ISO_DATE_REGEX.test(values.dueDate.trim())) {
    errors.dueDate = 'Due date must be in YYYY-MM-DD format'
  }

  return errors
}

export function buildCreateIssuePayload(values: CreateIssueFormValues): CreateIssueRequest {
  const trimmedDescription = values.description.trim()
  const trimmedAssigneeId = values.assigneeId.trim()
  const trimmedDueDate = values.dueDate.trim()

  return {
    title: values.title.trim(),
    issueType: values.issueType as IssueType,
    priority: values.priority as IssuePriority,
    ...(trimmedDescription ? { description: trimmedDescription } : {}),
    ...(trimmedAssigneeId ? { assigneeId: trimmedAssigneeId } : {}),
    ...(trimmedDueDate ? { dueDate: trimmedDueDate } : {}),
  }
}

export interface UpdateIssueFormValues {
  title: string
  description: string
  issueType: IssueType
  priority: IssuePriority
  assigneeId: string
  dueDate: string
}

export function getInitialUpdateIssueFormValues(issue: IssueResponse): UpdateIssueFormValues {
  return {
    title: issue.title,
    description: issue.description ?? '',
    issueType: issue.issueType,
    priority: issue.priority,
    assigneeId: issue.assigneeId ?? '',
    dueDate: issue.dueDate ?? '',
  }
}

export function validateUpdateIssueForm(values: UpdateIssueFormValues): CreateIssueFieldErrors {
  return validateCreateIssueForm(values)
}

export function buildUpdateIssuePayload(
  issue: IssueResponse,
  values: UpdateIssueFormValues,
): UpdateIssueRequest {
  const payload: UpdateIssueRequest = {}
  const trimmedTitle = values.title.trim()
  if (trimmedTitle !== issue.title) {
    payload.title = trimmedTitle
  }

  const trimmedDescription = values.description.trim()
  const existingDescription = issue.description ?? ''
  if (trimmedDescription !== existingDescription) {
    payload.description = trimmedDescription
  }

  if (values.issueType !== issue.issueType) {
    payload.issueType = values.issueType
  }

  if (values.priority !== issue.priority) {
    payload.priority = values.priority
  }

  const nextAssigneeId = values.assigneeId.trim()
  const existingAssigneeId = issue.assigneeId ?? ''
  if (nextAssigneeId && nextAssigneeId !== existingAssigneeId) {
    payload.assigneeId = nextAssigneeId
  }

  const nextDueDate = values.dueDate.trim()
  const existingDueDate = issue.dueDate ?? ''
  if (nextDueDate && nextDueDate !== existingDueDate) {
    payload.dueDate = nextDueDate
  }

  return payload
}

export function hasIssueUpdateChanges(
  issue: IssueResponse,
  values: UpdateIssueFormValues,
): boolean {
  return Object.keys(buildUpdateIssuePayload(issue, values)).length > 0
}
