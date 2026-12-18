export const issueKeys = {
  all: (workspaceId: string) => ['workspaces', workspaceId, 'issues'] as const,
  projectAll: (workspaceId: string, projectId: string) =>
    ['workspaces', workspaceId, 'projects', projectId, 'issues'] as const,
  lists: (workspaceId: string, projectId: string) =>
    ['workspaces', workspaceId, 'projects', projectId, 'issues', 'list'] as const,
  list: (workspaceId: string, projectId: string, params: Record<string, string | number>) =>
    ['workspaces', workspaceId, 'projects', projectId, 'issues', 'list', params] as const,
  detail: (workspaceId: string, projectId: string, issueId: string) =>
    ['workspaces', workspaceId, 'projects', projectId, 'issues', 'detail', issueId] as const,
}

export const issueCommentKeys = {
  all: () => ['issue-comments'] as const,
  issueAll: (workspaceId: string, projectId: string, issueId: string) =>
    ['workspaces', workspaceId, 'projects', projectId, 'issues', issueId, 'comments'] as const,
  list: (
    workspaceId: string,
    projectId: string,
    issueId: string,
    params: { page: number; size: number },
  ) =>
    [
      'workspaces',
      workspaceId,
      'projects',
      projectId,
      'issues',
      issueId,
      'comments',
      'list',
      params,
    ] as const,
}

export const issueActivityKeys = {
  all: () => ['issue-activities'] as const,
  issueAll: (workspaceId: string, projectId: string, issueId: string) =>
    ['workspaces', workspaceId, 'projects', projectId, 'issues', issueId, 'activities'] as const,
  list: (
    workspaceId: string,
    projectId: string,
    issueId: string,
    params: Record<string, string | number>,
  ) =>
    [
      'workspaces',
      workspaceId,
      'projects',
      projectId,
      'issues',
      issueId,
      'activities',
      'list',
      params,
    ] as const,
}

export const issueAttachmentKeys = {
  all: () => ['issue-attachments'] as const,
  issueAll: (workspaceId: string, projectId: string, issueId: string) =>
    ['workspaces', workspaceId, 'projects', projectId, 'issues', issueId, 'attachments'] as const,
  list: (
    workspaceId: string,
    projectId: string,
    issueId: string,
    params: { page: number; size: number },
  ) =>
    [
      'workspaces',
      workspaceId,
      'projects',
      projectId,
      'issues',
      issueId,
      'attachments',
      'list',
      params,
    ] as const,
}
