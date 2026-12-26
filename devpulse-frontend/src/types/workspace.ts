export type WorkspaceRole = 'ADMIN' | 'MAINTAINER' | 'MEMBER'

export type QaRole = 'NONE' | 'QA' | 'QA_LEAD' | 'DEVELOPER' | 'PROJECT_MANAGER'

export type EffectiveQaRole = QaRole | 'ADMIN'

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
  qaRole: QaRole
  effectiveQaRole: EffectiveQaRole
  joinedAt: string
}

export interface UpdateWorkspaceMemberQaRoleRequest {
  qaRole: QaRole
}

export interface AddWorkspaceMemberRequest {
  email: string
  role: WorkspaceRole
}

export interface UpdateWorkspaceMemberRoleRequest {
  role: WorkspaceRole
}
