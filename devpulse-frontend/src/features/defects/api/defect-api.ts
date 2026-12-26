import { apiClient } from '@/api/client'
import type {
  ArchiveDefectRequest,
  AssignDefectRequest,
  CreateDefectLinkRequest,
  CreateDefectRequest,
  DefectActivityPageResponse,
  DefectActivityType,
  DefectAttachmentPageResponse,
  DefectAttachmentResponse,
  DefectBulkActionRequest,
  DefectBulkActionResponse,
  DefectCommentPageResponse,
  DefectCommentResponse,
  DefectLinkResponse,
  DefectListParams,
  DefectPageResponse,
  DefectResponse,
  DefectTransitionRequest,
  EvidenceCategory,
  UpdateDefectRequest,
} from '@/types/defect'

export function buildDefectListQueryParams(params: DefectListParams): URLSearchParams {
  const sp = new URLSearchParams()
  const appendList = (key: string, values?: string[]) => {
    if (values && values.length > 0) {
      values.forEach((v) => sp.append(key, v))
    }
  }
  appendList('projectIds', params.projectIds)
  appendList('statuses', params.statuses)
  appendList('severities', params.severities)
  appendList('priorities', params.priorities)
  appendList('environments', params.environments)
  appendList('resolutionTypes', params.resolutionTypes)
  appendList('modules', params.modules)
  appendList('labelIds', params.labelIds)
  if (params.reporterId) sp.set('reporterId', params.reporterId)
  if (params.assigneeId) sp.set('assigneeId', params.assigneeId)
  if (params.qaOwnerId) sp.set('qaOwnerId', params.qaOwnerId)
  if (params.unassigned !== undefined) sp.set('unassigned', String(params.unassigned))
  if (params.foundInBuild) sp.set('foundInBuild', params.foundInBuild)
  if (params.fixedInBuild) sp.set('fixedInBuild', params.fixedInBuild)
  if (params.isReopened !== undefined) sp.set('isReopened', String(params.isReopened))
  if (params.includeArchived !== undefined) sp.set('includeArchived', String(params.includeArchived))
  if (params.createdFrom) sp.set('createdFrom', params.createdFrom)
  if (params.createdTo) sp.set('createdTo', params.createdTo)
  if (params.dueBefore) sp.set('dueBefore', params.dueBefore)
  if (params.search?.trim()) sp.set('search', params.search.trim())
  if (params.page !== undefined) sp.set('page', String(params.page))
  if (params.size !== undefined) sp.set('size', String(params.size))
  if (params.sort) sp.set('sort', params.sort)
  return sp
}

export const defectApi = {
  async list(workspaceId: string, params: DefectListParams = {}): Promise<DefectPageResponse> {
    const query = buildDefectListQueryParams(params).toString()
    const url = query
      ? `/api/v1/workspaces/${workspaceId}/defects?${query}`
      : `/api/v1/workspaces/${workspaceId}/defects`
    const response = await apiClient.get<DefectPageResponse>(url)
    return response.data
  },

  async getByWorkspace(workspaceId: string, defectId: string): Promise<DefectResponse> {
    const response = await apiClient.get<DefectResponse>(
      `/api/v1/workspaces/${workspaceId}/defects/${defectId}`,
    )
    return response.data
  },

  async create(
    workspaceId: string,
    projectId: string,
    payload: CreateDefectRequest,
  ): Promise<DefectResponse> {
    const response = await apiClient.post<DefectResponse>(
      `/api/v1/workspaces/${workspaceId}/projects/${projectId}/defects`,
      payload,
    )
    return response.data
  },

  async update(
    workspaceId: string,
    projectId: string,
    defectId: string,
    payload: UpdateDefectRequest,
  ): Promise<DefectResponse> {
    const response = await apiClient.patch<DefectResponse>(
      `/api/v1/workspaces/${workspaceId}/projects/${projectId}/defects/${defectId}`,
      payload,
    )
    return response.data
  },

  async assign(
    workspaceId: string,
    projectId: string,
    defectId: string,
    payload: AssignDefectRequest,
  ): Promise<DefectResponse> {
    const response = await apiClient.patch<DefectResponse>(
      `/api/v1/workspaces/${workspaceId}/projects/${projectId}/defects/${defectId}/assign`,
      payload,
    )
    return response.data
  },

  async transition(
    workspaceId: string,
    projectId: string,
    defectId: string,
    payload: DefectTransitionRequest,
  ): Promise<DefectResponse> {
    const response = await apiClient.post<DefectResponse>(
      `/api/v1/workspaces/${workspaceId}/projects/${projectId}/defects/${defectId}/transitions`,
      payload,
    )
    return response.data
  },

  async archive(
    workspaceId: string,
    projectId: string,
    defectId: string,
    payload: ArchiveDefectRequest,
  ): Promise<DefectResponse> {
    const response = await apiClient.post<DefectResponse>(
      `/api/v1/workspaces/${workspaceId}/projects/${projectId}/defects/${defectId}/archive`,
      payload,
    )
    return response.data
  },

  async restore(
    workspaceId: string,
    projectId: string,
    defectId: string,
    payload: ArchiveDefectRequest,
  ): Promise<DefectResponse> {
    const response = await apiClient.post<DefectResponse>(
      `/api/v1/workspaces/${workspaceId}/projects/${projectId}/defects/${defectId}/restore`,
      payload,
    )
    return response.data
  },

  async bulkAction(
    workspaceId: string,
    payload: DefectBulkActionRequest,
  ): Promise<DefectBulkActionResponse> {
    const response = await apiClient.post<DefectBulkActionResponse>(
      `/api/v1/workspaces/${workspaceId}/defects/bulk`,
      payload,
    )
    return response.data
  },

  async exportCsv(workspaceId: string, params: DefectListParams = {}): Promise<Blob> {
    const query = buildDefectListQueryParams(params).toString()
    const url = query
      ? `/api/v1/workspaces/${workspaceId}/defects/export?${query}`
      : `/api/v1/workspaces/${workspaceId}/defects/export`
    const response = await apiClient.get<Blob>(url, { responseType: 'blob' })
    return response.data
  },

  async listLinks(
    workspaceId: string,
    projectId: string,
    defectId: string,
  ): Promise<DefectLinkResponse[]> {
    const response = await apiClient.get<DefectLinkResponse[]>(
      `/api/v1/workspaces/${workspaceId}/projects/${projectId}/defects/${defectId}/links`,
    )
    return response.data
  },

  async createLink(
    workspaceId: string,
    projectId: string,
    defectId: string,
    payload: CreateDefectLinkRequest,
  ): Promise<DefectLinkResponse> {
    const response = await apiClient.post<DefectLinkResponse>(
      `/api/v1/workspaces/${workspaceId}/projects/${projectId}/defects/${defectId}/links`,
      payload,
    )
    return response.data
  },

  async deleteLink(
    workspaceId: string,
    projectId: string,
    defectId: string,
    linkId: string,
  ): Promise<void> {
    await apiClient.delete(
      `/api/v1/workspaces/${workspaceId}/projects/${projectId}/defects/${defectId}/links/${linkId}`,
    )
  },

  async listComments(
    workspaceId: string,
    projectId: string,
    defectId: string,
    page = 0,
    size = 20,
  ): Promise<DefectCommentPageResponse> {
    const response = await apiClient.get<DefectCommentPageResponse>(
      `/api/v1/workspaces/${workspaceId}/projects/${projectId}/defects/${defectId}/comments?page=${page}&size=${size}`,
    )
    return response.data
  },

  async createComment(
    workspaceId: string,
    projectId: string,
    defectId: string,
    content: string,
    internal = false,
  ): Promise<DefectCommentResponse> {
    const response = await apiClient.post<DefectCommentResponse>(
      `/api/v1/workspaces/${workspaceId}/projects/${projectId}/defects/${defectId}/comments`,
      { content, internal },
    )
    return response.data
  },

  async updateComment(
    workspaceId: string,
    projectId: string,
    defectId: string,
    commentId: string,
    content: string,
  ): Promise<DefectCommentResponse> {
    const response = await apiClient.patch<DefectCommentResponse>(
      `/api/v1/workspaces/${workspaceId}/projects/${projectId}/defects/${defectId}/comments/${commentId}`,
      { content },
    )
    return response.data
  },

  async deleteComment(
    workspaceId: string,
    projectId: string,
    defectId: string,
    commentId: string,
  ): Promise<void> {
    await apiClient.delete(
      `/api/v1/workspaces/${workspaceId}/projects/${projectId}/defects/${defectId}/comments/${commentId}`,
    )
  },

  async listAttachments(
    workspaceId: string,
    projectId: string,
    defectId: string,
    evidenceCategory?: EvidenceCategory,
    page = 0,
    size = 20,
  ): Promise<DefectAttachmentPageResponse> {
    const sp = new URLSearchParams({ page: String(page), size: String(size) })
    if (evidenceCategory) sp.set('evidenceCategory', evidenceCategory)
    const response = await apiClient.get<DefectAttachmentPageResponse>(
      `/api/v1/workspaces/${workspaceId}/projects/${projectId}/defects/${defectId}/attachments?${sp.toString()}`,
    )
    return response.data
  },

  async uploadAttachment(
    workspaceId: string,
    projectId: string,
    defectId: string,
    file: File,
    evidenceCategory: EvidenceCategory,
  ): Promise<DefectAttachmentResponse> {
    const formData = new FormData()
    formData.append('file', file)
    formData.append('evidenceCategory', evidenceCategory)
    const response = await apiClient.post<DefectAttachmentResponse>(
      `/api/v1/workspaces/${workspaceId}/projects/${projectId}/defects/${defectId}/attachments`,
      formData,
      { headers: { 'Content-Type': 'multipart/form-data' } },
    )
    return response.data
  },

  async downloadAttachment(
    workspaceId: string,
    projectId: string,
    defectId: string,
    attachmentId: string,
  ): Promise<Blob> {
    const response = await apiClient.get<Blob>(
      `/api/v1/workspaces/${workspaceId}/projects/${projectId}/defects/${defectId}/attachments/${attachmentId}/download`,
      { responseType: 'blob' },
    )
    return response.data
  },

  async deleteAttachment(
    workspaceId: string,
    projectId: string,
    defectId: string,
    attachmentId: string,
  ): Promise<void> {
    await apiClient.delete(
      `/api/v1/workspaces/${workspaceId}/projects/${projectId}/defects/${defectId}/attachments/${attachmentId}`,
    )
  },

  async listActivities(
    workspaceId: string,
    projectId: string,
    defectId: string,
    params: { activityType?: DefectActivityType; fieldName?: string; page?: number; size?: number } = {},
  ): Promise<DefectActivityPageResponse> {
    const sp = new URLSearchParams({
      page: String(params.page ?? 0),
      size: String(params.size ?? 25),
    })
    if (params.activityType) sp.set('activityType', params.activityType)
    if (params.fieldName) sp.set('fieldName', params.fieldName)
    const response = await apiClient.get<DefectActivityPageResponse>(
      `/api/v1/workspaces/${workspaceId}/projects/${projectId}/defects/${defectId}/activities?${sp.toString()}`,
    )
    return response.data
  },
}
