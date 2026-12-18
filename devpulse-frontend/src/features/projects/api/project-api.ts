import { apiClient } from '@/api/client'
import type {
  CreateProjectRequest,
  ProjectListParams,
  ProjectPageResponse,
  ProjectResponse,
  UpdateProjectRequest,
  UpdateProjectStatusRequest,
} from '@/types/project'

export const projectApi = {
  async list(
    workspaceId: string,
    params: ProjectListParams = {},
  ): Promise<ProjectPageResponse> {
    const { page = 0, size = 20, sort = 'createdAt,DESC' } = params
    const response = await apiClient.get<ProjectPageResponse>(
      `/api/v1/workspaces/${workspaceId}/projects`,
      {
        params: { page, size, sort },
      },
    )
    return response.data
  },

  async getById(workspaceId: string, projectId: string): Promise<ProjectResponse> {
    const response = await apiClient.get<ProjectResponse>(
      `/api/v1/workspaces/${workspaceId}/projects/${projectId}`,
    )
    return response.data
  },

  async create(workspaceId: string, payload: CreateProjectRequest): Promise<ProjectResponse> {
    const response = await apiClient.post<ProjectResponse>(
      `/api/v1/workspaces/${workspaceId}/projects`,
      payload,
    )
    return response.data
  },

  async update(
    workspaceId: string,
    projectId: string,
    payload: UpdateProjectRequest,
  ): Promise<ProjectResponse> {
    const response = await apiClient.patch<ProjectResponse>(
      `/api/v1/workspaces/${workspaceId}/projects/${projectId}`,
      payload,
    )
    return response.data
  },

  async updateStatus(
    workspaceId: string,
    projectId: string,
    payload: UpdateProjectStatusRequest,
  ): Promise<ProjectResponse> {
    const response = await apiClient.patch<ProjectResponse>(
      `/api/v1/workspaces/${workspaceId}/projects/${projectId}/status`,
      payload,
    )
    return response.data
  },

  async delete(workspaceId: string, projectId: string): Promise<void> {
    await apiClient.delete(`/api/v1/workspaces/${workspaceId}/projects/${projectId}`)
  },
}
