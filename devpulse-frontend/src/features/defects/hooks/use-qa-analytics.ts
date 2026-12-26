import { useQuery } from '@tanstack/react-query'
import { qaAnalyticsApi } from '../api/qa-analytics-api'
import { qaAnalyticsKeys } from '../lib/defect-query-keys'

export function useQaSummaryQuery(workspaceId: string | undefined, projectId?: string) {
  return useQuery({
    queryKey: qaAnalyticsKeys.summary(workspaceId ?? '', projectId),
    queryFn: () => qaAnalyticsApi.getSummary(workspaceId!, projectId),
    enabled: Boolean(workspaceId),
  })
}

export function useQaTrendsQuery(
  workspaceId: string | undefined,
  params: { projectId?: string; startDate?: string; endDate?: string } = {},
) {
  return useQuery({
    queryKey: qaAnalyticsKeys.trends(workspaceId ?? '', params.projectId, params.startDate, params.endDate),
    queryFn: () => qaAnalyticsApi.getTrends(workspaceId!, params),
    enabled: Boolean(workspaceId),
  })
}

export function useQaWorkloadQuery(workspaceId: string | undefined, projectId?: string) {
  return useQuery({
    queryKey: qaAnalyticsKeys.workload(workspaceId ?? '', projectId),
    queryFn: () => qaAnalyticsApi.getWorkload(workspaceId!, projectId),
    enabled: Boolean(workspaceId),
  })
}
