export type WorkspaceRole = 'ADMIN' | 'MAINTAINER' | 'MEMBER'

export interface WorkspaceResponse {
  id: string
  name: string
  slug: string
  description: string | null
  role: WorkspaceRole
  createdAt: string
  updatedAt: string
}

export interface CreateWorkspaceRequest {
  name: string
  description?: string
}

export interface UpdateWorkspaceRequest {
  name: string
  description?: string | null
}

export interface WorkspaceMemberResponse {
  userId: string
  fullName: string
  email: string
  role: WorkspaceRole
  joinedAt: string
}

export interface AddWorkspaceMemberRequest {
  email: string
  role: WorkspaceRole
}

export interface UpdateWorkspaceMemberRoleRequest {
  role: WorkspaceRole
}
