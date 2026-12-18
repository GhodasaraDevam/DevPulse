export type ProjectStatus = 'PLANNED' | 'ACTIVE' | 'ON_HOLD' | 'COMPLETED' | 'ARCHIVED'

export interface ProjectResponse {
  id: string
  workspaceId: string
  name: string
  projectKey: string
  description: string | null
  status: ProjectStatus
  createdBy: string | null
  createdAt: string
  updatedAt: string
}

export interface ProjectPageResponse {
  content: ProjectResponse[]
  page: number
  size: number
  totalElements: number
  totalPages: number
  first: boolean
  last: boolean
}

export interface CreateProjectRequest {
  name: string
  projectKey: string
  description?: string
}

export interface UpdateProjectRequest {
  name?: string
  description?: string
}

export interface UpdateProjectStatusRequest {
  status: ProjectStatus
}

export interface ProjectListParams {
  page?: number
  size?: number
  sort?: string
}
