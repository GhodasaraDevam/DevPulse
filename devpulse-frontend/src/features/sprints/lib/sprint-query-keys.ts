import { issueActivityKeys, issueKeys } from '../../issues/lib/issue-query-keys.ts'

export interface SprintQueryInvalidator {
  invalidateQueries: (filters: { queryKey: readonly unknown[] }) => Promise<void> | void
}

export const sprintKeys = {
  all: (workspaceId: string, projectId: string) =>
    ['workspaces', workspaceId, 'projects', projectId, 'sprints'] as const,
  lists: (workspaceId: string, projectId: string) =>
    ['workspaces', workspaceId, 'projects', projectId, 'sprints', 'list'] as const,
  list: (workspaceId: string, projectId: string, params: Record<string, string | number>) =>
    ['workspaces', workspaceId, 'projects', projectId, 'sprints', 'list', params] as const,
  detail: (workspaceId: string, projectId: string, sprintId: string) =>
    ['workspaces', workspaceId, 'projects', projectId, 'sprints', 'detail', sprintId] as const,
  issuesAll: (workspaceId: string, projectId: string, sprintId: string) =>
    ['workspaces', workspaceId, 'projects', projectId, 'sprints', sprintId, 'issues'] as const,
  assignedIssueIds: (workspaceId: string, projectId: string) =>
    ['workspaces', workspaceId, 'projects', projectId, 'sprints', 'assigned-issue-ids'] as const,
  issuesList: (
    workspaceId: string,
    projectId: string,
    sprintId: string,
    params: Record<string, string | number>,
  ) =>
    [
      'workspaces',
      workspaceId,
      'projects',
      projectId,
      'sprints',
      sprintId,
      'issues',
      'list',
      params,
    ] as const,
}

export function getSprintMutationInvalidationKeys(
  workspaceId: string,
  projectId: string,
  sprintId?: string,
): Array<readonly unknown[]> {
  const keys: Array<readonly unknown[]> = [
    sprintKeys.lists(workspaceId, projectId),
    sprintKeys.assignedIssueIds(workspaceId, projectId),
  ]
  if (sprintId) {
    keys.push(sprintKeys.detail(workspaceId, projectId, sprintId))
  }
  return keys
}

export function getSprintIssueMutationInvalidationKeys(
  workspaceId: string,
  projectId: string,
  sprintId: string,
  issueId?: string,
): Array<readonly unknown[]> {
  const keys: Array<readonly unknown[]> = [
    sprintKeys.lists(workspaceId, projectId),
    sprintKeys.assignedIssueIds(workspaceId, projectId),
    sprintKeys.detail(workspaceId, projectId, sprintId),
    sprintKeys.issuesAll(workspaceId, projectId, sprintId),
  ]
  if (issueId) {
    keys.push(
      issueKeys.detail(workspaceId, projectId, issueId),
      issueActivityKeys.issueAll(workspaceId, projectId, issueId),
    )
  }
  return keys
}

export async function invalidateSprintQueries(
  invalidator: SprintQueryInvalidator,
  keys: ReadonlyArray<readonly unknown[]>,
): Promise<void> {
  await Promise.all(keys.map((queryKey) => invalidator.invalidateQueries({ queryKey })))
}
