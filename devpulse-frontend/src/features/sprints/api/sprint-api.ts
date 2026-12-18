import { apiClient } from '@/api/client'
import type { IssuePageResponse } from '@/types/issue'
import type {
  CreateSprintRequest,
  SprintIssueListParams,
  SprintListParams,
  SprintPageResponse,
  SprintResponse,
  UpdateSprintRequest,
} from '@/types/sprint'

function buildSprintBasePath(workspaceId: string, projectId: string): string {
  return `/api/v1/workspaces/${encodeURIComponent(workspaceId)}/projects/${encodeURIComponent(projectId)}/sprints`
}

export function buildSprintListQueryParams(
  params: SprintListParams = {},
): Record<string, string | number> {
  const query: Record<string, string | number> = {
    page: params.page ?? 0,
    size: params.size ?? 20,
    sort: params.sort ?? 'startDate,DESC',
  }

  if (params.status) {
    query.status = params.status
  }

  return query
}

export function buildSprintIssueListQueryParams(
  params: SprintIssueListParams = {},
): Record<string, string | number> {
  return {
    page: params.page ?? 0,
    size: params.size ?? 20,
    sort: params.sort ?? 'addedAt,DESC',
  }
}

export const sprintApi = {
  async list(
    workspaceId: string,
    projectId: string,
    params: SprintListParams = {},
  ): Promise<SprintPageResponse> {
    const response = await apiClient.get<SprintPageResponse>(
      buildSprintBasePath(workspaceId, projectId),
      {
        params: buildSprintListQueryParams(params),
      },
    )
    return response.data
  },

  async get(workspaceId: string, projectId: string, sprintId: string): Promise<SprintResponse> {
    const response = await apiClient.get<SprintResponse>(
      `${buildSprintBasePath(workspaceId, projectId)}/${encodeURIComponent(sprintId)}`,
    )
    return response.data
  },

  async create(
    workspaceId: string,
    projectId: string,
    data: CreateSprintRequest,
  ): Promise<SprintResponse> {
    const response = await apiClient.post<SprintResponse>(
      buildSprintBasePath(workspaceId, projectId),
      data,
    )
    return response.data
  },

  async update(
    workspaceId: string,
    projectId: string,
    sprintId: string,
    data: UpdateSprintRequest,
  ): Promise<SprintResponse> {
    const response = await apiClient.patch<SprintResponse>(
      `${buildSprintBasePath(workspaceId, projectId)}/${encodeURIComponent(sprintId)}`,
      data,
    )
    return response.data
  },

  async delete(workspaceId: string, projectId: string, sprintId: string): Promise<void> {
    await apiClient.delete(
      `${buildSprintBasePath(workspaceId, projectId)}/${encodeURIComponent(sprintId)}`,
    )
  },

  async start(workspaceId: string, projectId: string, sprintId: string): Promise<SprintResponse> {
    const response = await apiClient.patch<SprintResponse>(
      `${buildSprintBasePath(workspaceId, projectId)}/${encodeURIComponent(sprintId)}/start`,
    )
    return response.data
  },

  async complete(
    workspaceId: string,
    projectId: string,
    sprintId: string,
  ): Promise<SprintResponse> {
    const response = await apiClient.patch<SprintResponse>(
      `${buildSprintBasePath(workspaceId, projectId)}/${encodeURIComponent(sprintId)}/complete`,
    )
    return response.data
  },

  async listIssues(
    workspaceId: string,
    projectId: string,
    sprintId: string,
    params: SprintIssueListParams = {},
  ): Promise<IssuePageResponse> {
    const response = await apiClient.get<IssuePageResponse>(
      `${buildSprintBasePath(workspaceId, projectId)}/${encodeURIComponent(sprintId)}/issues`,
      {
        params: buildSprintIssueListQueryParams(params),
      },
    )
    return response.data
  },

  async addIssue(
    workspaceId: string,
    projectId: string,
    sprintId: string,
    issueId: string,
  ): Promise<void> {
    await apiClient.post(
      `${buildSprintBasePath(workspaceId, projectId)}/${encodeURIComponent(sprintId)}/issues/${encodeURIComponent(issueId)}`,
    )
  },

  async removeIssue(
    workspaceId: string,
    projectId: string,
    sprintId: string,
    issueId: string,
  ): Promise<void> {
    await apiClient.delete(
      `${buildSprintBasePath(workspaceId, projectId)}/${encodeURIComponent(sprintId)}/issues/${encodeURIComponent(issueId)}`,
    )
  },
}
