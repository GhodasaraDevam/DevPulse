export const githubKeys = {
  all: (workspaceId: string, projectId: string) =>
    ['workspaces', workspaceId, 'projects', projectId, 'github'] as const,
  project: (workspaceId: string, projectId: string) =>
    ['workspaces', workspaceId, 'projects', projectId, 'github', 'repository'] as const,
  webhookHealth: (workspaceId: string, projectId: string) =>
    ['workspaces', workspaceId, 'projects', projectId, 'github', 'webhook-health'] as const,
  appStatus: (workspaceId: string, projectId: string) =>
    ['workspaces', workspaceId, 'projects', projectId, 'github', 'app', 'status'] as const,
  appRepositories: (workspaceId: string, projectId: string, page: number, perPage: number) =>
    [
      'workspaces',
      workspaceId,
      'projects',
      projectId,
      'github',
      'app',
      'repositories',
      page,
      perPage,
    ] as const,
  issueReferences: (workspaceId: string, projectId: string, issueId: string) =>
    [
      'workspaces',
      workspaceId,
      'projects',
      projectId,
      'issues',
      issueId,
      'github-references',
    ] as const,
}
