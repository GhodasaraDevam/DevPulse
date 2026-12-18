import { apiClient } from '@/api/client'
import type {
  CreateIssueCommentRequest,
  IssueCommentListParams,
  IssueCommentPageResponse,
  IssueCommentResponse,
  UpdateIssueCommentRequest,
} from '@/types/issue'

const DEFAULT_PAGE = 0
const DEFAULT_SIZE = 20
const MAX_SIZE = 100

export function buildIssueCommentListQueryParams(
  params: IssueCommentListParams = {},
): { page: number; size: number } {
  const safePage = Math.max(params.page ?? DEFAULT_PAGE, 0)
  const safeSize = Math.min(Math.max(params.size ?? DEFAULT_SIZE, 1), MAX_SIZE)
  return { page: safePage, size: safeSize }
}

export const issueCommentApi = {
  async listComments(
    workspaceId: string,
    projectId: string,
    issueId: string,
    params: IssueCommentListParams = {},
  ): Promise<IssueCommentPageResponse> {
    const response = await apiClient.get<IssueCommentPageResponse>(
      `/api/v1/workspaces/${workspaceId}/projects/${projectId}/issues/${issueId}/comments`,
      {
        params: buildIssueCommentListQueryParams(params),
      },
    )
    return response.data
  },

  async createComment(
    workspaceId: string,
    projectId: string,
    issueId: string,
    request: CreateIssueCommentRequest,
  ): Promise<IssueCommentResponse> {
    const response = await apiClient.post<IssueCommentResponse>(
      `/api/v1/workspaces/${workspaceId}/projects/${projectId}/issues/${issueId}/comments`,
      request,
    )
    return response.data
  },

  async updateComment(
    workspaceId: string,
    projectId: string,
    issueId: string,
    commentId: string,
    request: UpdateIssueCommentRequest,
  ): Promise<IssueCommentResponse> {
    const response = await apiClient.patch<IssueCommentResponse>(
      `/api/v1/workspaces/${workspaceId}/projects/${projectId}/issues/${issueId}/comments/${commentId}`,
      request,
    )
    return response.data
  },

  async deleteComment(
    workspaceId: string,
    projectId: string,
    issueId: string,
    commentId: string,
  ): Promise<void> {
    await apiClient.delete(
      `/api/v1/workspaces/${workspaceId}/projects/${projectId}/issues/${issueId}/comments/${commentId}`,
    )
  },
}
