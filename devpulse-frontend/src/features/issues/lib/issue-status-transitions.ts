import type { IssueStatus } from '@/types/issue'

const ALLOWED_ISSUE_TRANSITIONS: Record<IssueStatus, readonly IssueStatus[]> = {
  BACKLOG: ['TODO', 'CANCELLED'],
  TODO: ['IN_PROGRESS', 'BACKLOG', 'CANCELLED'],
  IN_PROGRESS: ['IN_REVIEW', 'TODO', 'CANCELLED'],
  IN_REVIEW: ['IN_PROGRESS', 'DONE', 'CANCELLED'],
  DONE: ['TODO'],
  CANCELLED: ['TODO'],
}

const ISSUE_STATUS_LABELS: Record<IssueStatus, string> = {
  BACKLOG: 'Backlog',
  TODO: 'To Do',
  IN_PROGRESS: 'In Progress',
  IN_REVIEW: 'In Review',
  DONE: 'Done',
  CANCELLED: 'Cancelled',
}

export function getIssueStatusLabel(status: IssueStatus): string {
  return ISSUE_STATUS_LABELS[status]
}

export function getAllowedIssueStatusTransitions(currentStatus: IssueStatus): readonly IssueStatus[] {
  return ALLOWED_ISSUE_TRANSITIONS[currentStatus]
}

export function canTransitionIssueStatus(
  fromStatus: IssueStatus,
  toStatus: IssueStatus,
): boolean {
  return ALLOWED_ISSUE_TRANSITIONS[fromStatus].includes(toStatus)
}
