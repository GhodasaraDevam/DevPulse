import { analyticsClient } from '@/api/analyticsClient'
import type {
  QaDefectSummaryResponse,
  QaDefectTrendsResponse,
  QaWorkloadResponse,
} from '@/types/qa-analytics'

export const qaAnalyticsApi = {
  async getSummary(workspaceId: string, projectId?: string): Promise<QaDefectSummaryResponse> {
    const query = projectId ? `?project_id=${encodeURIComponent(projectId)}` : ''
    const response = await analyticsClient.get<QaDefectSummaryResponse>(
      `/api/v1/analytics/workspaces/${workspaceId}/qa/summary${query}`,
    )
    return response.data
  },

  async getTrends(
    workspaceId: string,
    params: { projectId?: string; startDate?: string; endDate?: string } = {},
  ): Promise<QaDefectTrendsResponse> {
    const sp = new URLSearchParams()
    if (params.projectId) sp.set('project_id', params.projectId)
    if (params.startDate) sp.set('start_date', params.startDate)
    if (params.endDate) sp.set('end_date', params.endDate)
    const query = sp.toString()
    const response = await analyticsClient.get<QaDefectTrendsResponse>(
      `/api/v1/analytics/workspaces/${workspaceId}/qa/trends${query ? `?${query}` : ''}`,
    )
    return response.data
  },

  async getWorkload(workspaceId: string, projectId?: string): Promise<QaWorkloadResponse> {
    const query = projectId ? `?project_id=${encodeURIComponent(projectId)}` : ''
    const response = await analyticsClient.get<QaWorkloadResponse>(
      `/api/v1/analytics/workspaces/${workspaceId}/qa/workload${query}`,
    )
    return response.data
  },
}
