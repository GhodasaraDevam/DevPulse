import type { IssueActivityPageResponse, IssueActivityType } from '@/types/issue'

export const DEFAULT_ACTIVITIES_PAGE_SIZE = 20

export type ActivityIconKey =
  | 'plus-circle'
  | 'pencil'
  | 'flag'
  | 'user-check'
  | 'calendar'
  | 'arrow-right-circle'
  | 'tag'
  | 'message-square'
  | 'message-square-diff'
  | 'message-square-x'
  | 'milestone'
  | 'paperclip'
  | 'git-commit'
  | 'git-pull-request'
  | 'git-merge'
  | 'activity'

export interface ActivityTypePresentation {
  label: string
  icon: ActivityIconKey
}

export const ACTIVITY_TYPE_PRESENTATION: Record<IssueActivityType, ActivityTypePresentation> = {
  ISSUE_CREATED: { label: 'Issue created', icon: 'plus-circle' },
  ISSUE_UPDATED: { label: 'Issue updated', icon: 'pencil' },
  PRIORITY_CHANGED: { label: 'Priority changed', icon: 'flag' },
  ASSIGNEE_CHANGED: { label: 'Assignee changed', icon: 'user-check' },
  DUE_DATE_CHANGED: { label: 'Due date changed', icon: 'calendar' },
  STATUS_CHANGED: { label: 'Status changed', icon: 'arrow-right-circle' },
  LABEL_ADDED: { label: 'Label added', icon: 'tag' },
  LABEL_REMOVED: { label: 'Label removed', icon: 'tag' },
  COMMENT_ADDED: { label: 'Comment added', icon: 'message-square' },
  COMMENT_UPDATED: { label: 'Comment updated', icon: 'message-square-diff' },
  COMMENT_DELETED: { label: 'Comment deleted', icon: 'message-square-x' },
  SPRINT_ASSIGNED: { label: 'Sprint assigned', icon: 'milestone' },
  SPRINT_REMOVED: { label: 'Sprint removed', icon: 'milestone' },
  ATTACHMENT_ADDED: { label: 'Attachment added', icon: 'paperclip' },
  ATTACHMENT_DELETED: { label: 'Attachment deleted', icon: 'paperclip' },
  GITHUB_COMMIT_LINKED: { label: 'Commit linked', icon: 'git-commit' },
  GITHUB_PULL_REQUEST_OPENED: { label: 'PR opened', icon: 'git-pull-request' },
  GITHUB_PULL_REQUEST_UPDATED: { label: 'PR updated', icon: 'git-pull-request' },
  GITHUB_PULL_REQUEST_MERGED: { label: 'PR merged', icon: 'git-merge' },
}

export function getActivityTypePresentation(
  activityType: IssueActivityType | (string & {}),
): ActivityTypePresentation {
  if (Object.prototype.hasOwnProperty.call(ACTIVITY_TYPE_PRESENTATION, activityType)) {
    return ACTIVITY_TYPE_PRESENTATION[activityType as IssueActivityType]
  }
  const raw = typeof activityType === 'string' ? activityType.trim() : ''
  return {
    label: raw || 'Activity',
    icon: 'activity',
  }
}

export function resolveActivityActorName(
  actorName: string | null | undefined,
  actorId: string | null | undefined,
): string {
  const trimmed = actorName?.trim()
  if (trimmed) {
    return trimmed
  }
  return actorId ? 'Unknown member' : 'System'
}

export interface ActivityPaginationState {
  currentPage: number
  totalPages: number
  canGoPrevious: boolean
  canGoNext: boolean
}

export function getActivityPaginationState(
  pageData: Pick<IssueActivityPageResponse, 'page' | 'totalPages' | 'first' | 'last'> | undefined,
  isFetching: boolean,
): ActivityPaginationState {
  if (!pageData) {
    return {
      currentPage: 1,
      totalPages: 1,
      canGoPrevious: false,
      canGoNext: false,
    }
  }
  const totalPages = Math.max(pageData.totalPages, 1)
  return {
    currentPage: pageData.page + 1,
    totalPages,
    canGoPrevious: !pageData.first && pageData.page > 0 && !isFetching,
    canGoNext: !pageData.last && pageData.page + 1 < pageData.totalPages && !isFetching,
  }
}
