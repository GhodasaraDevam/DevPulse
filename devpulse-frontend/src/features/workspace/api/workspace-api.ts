import { apiClient } from '@/api/client'
import type {
  AddWorkspaceMemberRequest,
  CreateWorkspaceRequest,
  UpdateWorkspaceMemberQaRoleRequest,
  UpdateWorkspaceMemberRoleRequest,
  UpdateWorkspaceRequest,
  WorkspaceMemberResponse,
  WorkspaceResponse,
} from '@/types/workspace'

export const workspaceApi = {
  async list(): Promise<WorkspaceResponse[]> {
    const response = await apiClient.get<WorkspaceResponse[]>('/api/v1/workspaces')
    return response.data
  },

  async getById(workspaceId: string): Promise<WorkspaceResponse> {
    const response = await apiClient.get<WorkspaceResponse>(`/api/v1/workspaces/${workspaceId}`)
    return response.data
  },

  async create(payload: CreateWorkspaceRequest): Promise<WorkspaceResponse> {
    const response = await apiClient.post<WorkspaceResponse>('/api/v1/workspaces', payload)
    return response.data
  },

  async update(workspaceId: string, payload: UpdateWorkspaceRequest): Promise<WorkspaceResponse> {
    const response = await apiClient.patch<WorkspaceResponse>(
      `/api/v1/workspaces/${workspaceId}`,
      payload,
    )
    return response.data
  },

  async remove(workspaceId: string): Promise<void> {
    await apiClient.delete(`/api/v1/workspaces/${workspaceId}`)
  },

  async listMembers(workspaceId: string): Promise<WorkspaceMemberResponse[]> {
    const response = await apiClient.get<WorkspaceMemberResponse[]>(
      `/api/v1/workspaces/${workspaceId}/members`,
    )
    return response.data
  },

  async addMember(
    workspaceId: string,
    payload: AddWorkspaceMemberRequest,
  ): Promise<WorkspaceMemberResponse> {
    const response = await apiClient.post<WorkspaceMemberResponse>(
      `/api/v1/workspaces/${workspaceId}/members`,
      payload,
    )
    return response.data
  },

  async updateMemberRole(
    workspaceId: string,
    userId: string,
    payload: UpdateWorkspaceMemberRoleRequest,
  ): Promise<WorkspaceMemberResponse> {
    const response = await apiClient.patch<WorkspaceMemberResponse>(
      `/api/v1/workspaces/${workspaceId}/members/${userId}/role`,
      payload,
    )
    return response.data
  },

  async updateMemberQaRole(
    workspaceId: string,
    userId: string,
    payload: UpdateWorkspaceMemberQaRoleRequest,
  ): Promise<WorkspaceMemberResponse> {
    const response = await apiClient.patch<WorkspaceMemberResponse>(
      `/api/v1/workspaces/${workspaceId}/members/${userId}/qa-role`,
      payload,
    )
    return response.data
  },

  async removeMember(workspaceId: string, userId: string): Promise<void> {
    await apiClient.delete(`/api/v1/workspaces/${workspaceId}/members/${userId}`)
  },
}
