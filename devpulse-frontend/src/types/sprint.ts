export type SprintStatus = 'PLANNED' | 'ACTIVE' | 'COMPLETED'

export interface SprintResponse {
  id: string
  workspaceId: string
  projectId: string
  name: string
  goal: string | null
  startDate: string
  endDate: string
  status: SprintStatus
  issueCount: number
  createdAt: string
  updatedAt: string
}

export interface SprintPageResponse {
  content: SprintResponse[]
  page: number
  size: number
  totalElements: number
  totalPages: number
  first: boolean
  last: boolean
}

export interface CreateSprintRequest {
  name: string
  goal?: string | null
  startDate: string
  endDate: string
}

export interface UpdateSprintRequest {
  name?: string
  goal?: string | null
  startDate?: string
  endDate?: string
}

export interface SprintListParams {
  status?: SprintStatus
  page?: number
  size?: number
  sort?: string
}

export interface SprintIssueListParams {
  page?: number
  size?: number
  sort?: string
}
