import { apiClient } from '@/api/client'
import type {
  IssueAttachmentListParams,
  IssueAttachmentPageResponse,
  IssueAttachmentResponse,
} from '@/types/issue'

const DEFAULT_PAGE = 0
const DEFAULT_SIZE = 20
const MAX_SIZE = 100

export function buildIssueAttachmentListQueryParams(
  params: IssueAttachmentListParams = {},
): { page: number; size: number } {
  const safePage = Math.max(params.page ?? DEFAULT_PAGE, 0)
  const safeSize = Math.min(Math.max(params.size ?? DEFAULT_SIZE, 1), MAX_SIZE)
  return { page: safePage, size: safeSize }
}

export const issueAttachmentApi = {
  async listAttachments(
    workspaceId: string,
    projectId: string,
    issueId: string,
    params: IssueAttachmentListParams = {},
  ): Promise<IssueAttachmentPageResponse> {
    const response = await apiClient.get<IssueAttachmentPageResponse>(
      `/api/v1/workspaces/${workspaceId}/projects/${projectId}/issues/${issueId}/attachments`,
      {
        params: buildIssueAttachmentListQueryParams(params),
      },
    )
    return response.data
  },

  async uploadAttachment(
    workspaceId: string,
    projectId: string,
    issueId: string,
    file: File,
  ): Promise<IssueAttachmentResponse> {
    const formData = new FormData()
    formData.append('file', file)
    const response = await apiClient.post<IssueAttachmentResponse>(
      `/api/v1/workspaces/${workspaceId}/projects/${projectId}/issues/${issueId}/attachments`,
      formData,
      {
        headers: {
          'Content-Type': 'multipart/form-data',
        },
      },
    )
    return response.data
  },

  async downloadAttachment(
    workspaceId: string,
    projectId: string,
    issueId: string,
    attachmentId: string,
  ): Promise<Blob> {
    const response = await apiClient.get<Blob>(
      `/api/v1/workspaces/${workspaceId}/projects/${projectId}/issues/${issueId}/attachments/${attachmentId}/download`,
      {
        responseType: 'blob',
      },
    )
    return response.data
  },

  async deleteAttachment(
    workspaceId: string,
    projectId: string,
    issueId: string,
    attachmentId: string,
  ): Promise<void> {
    await apiClient.delete(
      `/api/v1/workspaces/${workspaceId}/projects/${projectId}/issues/${issueId}/attachments/${attachmentId}`,
    )
  },
}
