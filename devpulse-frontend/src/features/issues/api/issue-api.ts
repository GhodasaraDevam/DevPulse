import { apiClient } from '@/api/client'
import type {
  CreateIssueRequest,
  IssueListParams,
  IssuePageResponse,
  IssueResponse,
  UpdateIssueRequest,
  UpdateIssueStatusRequest,
} from '@/types/issue'

export function buildIssueListQueryParams(
  params: IssueListParams = {},
): Record<string, string | number> {
  const query: Record<string, string | number> = {
    page: params.page ?? 0,
    size: params.size ?? 20,
    sort: params.sort ?? 'createdAt,DESC',
  }

  if (params.status) query.status = params.status
  if (params.priority) query.priority = params.priority
  if (params.issueType) query.issueType = params.issueType
  if (params.assigneeId?.trim()) query.assigneeId = params.assigneeId.trim()
  if (params.reporterId?.trim()) query.reporterId = params.reporterId.trim()
  if (params.labelId?.trim()) query.labelId = params.labelId.trim()
  if (params.search?.trim()) query.search = params.search.trim()

  return query
}

export const issueApi = {
  async list(
    workspaceId: string,
    projectId: string,
    params: IssueListParams = {},
  ): Promise<IssuePageResponse> {
    const response = await apiClient.get<IssuePageResponse>(
      `/api/v1/workspaces/${workspaceId}/projects/${projectId}/issues`,
      {
        params: buildIssueListQueryParams(params),
      },
    )
    return response.data
  },

  async get(workspaceId: string, projectId: string, issueId: string): Promise<IssueResponse> {
    const response = await apiClient.get<IssueResponse>(
      `/api/v1/workspaces/${workspaceId}/projects/${projectId}/issues/${issueId}`,
    )
    return response.data
  },

  async create(
    workspaceId: string,
    projectId: string,
    data: CreateIssueRequest,
  ): Promise<IssueResponse> {
    const response = await apiClient.post<IssueResponse>(
      `/api/v1/workspaces/${workspaceId}/projects/${projectId}/issues`,
      data,
    )
    return response.data
  },

  async update(
    workspaceId: string,
    projectId: string,
    issueId: string,
    data: UpdateIssueRequest,
  ): Promise<IssueResponse> {
    const response = await apiClient.patch<IssueResponse>(
      `/api/v1/workspaces/${workspaceId}/projects/${projectId}/issues/${issueId}`,
      data,
    )
    return response.data
  },

  async updateStatus(
    workspaceId: string,
    projectId: string,
    issueId: string,
    data: UpdateIssueStatusRequest,
  ): Promise<IssueResponse> {
    const response = await apiClient.patch<IssueResponse>(
      `/api/v1/workspaces/${workspaceId}/projects/${projectId}/issues/${issueId}/status`,
      data,
    )
    return response.data
  },
}
