import type { ProjectListParams } from '../../../types/project.ts'

export const projectKeys = {
  all: (workspaceId: string) => ['workspaces', workspaceId, 'projects'] as const,
  list: (workspaceId: string, params: Required<ProjectListParams>) =>
    ['workspaces', workspaceId, 'projects', params] as const,
  detail: (workspaceId: string, projectId: string) =>
    ['workspaces', workspaceId, 'projects', 'detail', projectId] as const,
}
