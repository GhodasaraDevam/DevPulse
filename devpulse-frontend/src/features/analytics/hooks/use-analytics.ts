import { useQuery } from '@tanstack/react-query'
import axios from 'axios'
import { analyticsApi } from '../api/analytics-api.ts'
import { analyticsKeys } from '../lib/analytics-query-keys.ts'
import type {
  BottleneckParams,
  BottleneckResponse,
  BurndownParams,
  BurndownResponse,
  CycleTimeResponse,
  DateRangeAnalyticsParams,
  ThroughputResponse,
  VelocityResponse,
  WorkloadResponse,
} from '../../../types/analytics.ts'

export { analyticsKeys }

const NON_RETRYABLE_STATUSES = new Set([400, 401, 403, 404, 422])

export function shouldRetryAnalyticsRequest(failureCount: number, error: unknown): boolean {
  if (axios.isAxiosError(error)) {
    const status = error.response?.status
    if (status !== undefined && NON_RETRYABLE_STATUSES.has(status)) {
      return false
    }
  }
  return failureCount < 1
}

export function isValidAnalyticsDateRange(params?: DateRangeAnalyticsParams): boolean {
  if (!params?.start_date || !params?.end_date) {
    return true
  }
  return params.end_date >= params.start_date
}

export function isValidBottleneckParams(params?: BottleneckParams): boolean {
  if (!params) {
    return true
  }
  const values = [
    params.in_progress_hours,
    params.in_review_hours,
    params.todo_hours,
    params.default_hours,
  ]
  return values.every((v) => v === undefined || (typeof v === 'number' && Number.isFinite(v) && v > 0))
}

export function useVelocityQuery(
  workspaceId: string | null | undefined,
  projectId: string | null | undefined,
) {
  return useQuery<VelocityResponse>({
    queryKey: analyticsKeys.velocity(workspaceId ?? '', projectId ?? ''),
    queryFn: () => analyticsApi.getVelocity(workspaceId!, projectId!),
    enabled: Boolean(workspaceId) && Boolean(projectId),
    retry: shouldRetryAnalyticsRequest,
  })
}

export function useBurndownQuery(
  workspaceId: string | null | undefined,
  projectId: string | null | undefined,
  params?: BurndownParams,
) {
  return useQuery<BurndownResponse>({
    queryKey: analyticsKeys.burndown(workspaceId ?? '', projectId ?? '', params),
    queryFn: () => analyticsApi.getBurndown(workspaceId!, projectId!, params),
    enabled: Boolean(workspaceId) && Boolean(projectId),
    retry: shouldRetryAnalyticsRequest,
  })
}

export function useThroughputQuery(
  workspaceId: string | null | undefined,
  projectId: string | null | undefined,
  params?: DateRangeAnalyticsParams,
) {
  return useQuery<ThroughputResponse>({
    queryKey: analyticsKeys.throughput(workspaceId ?? '', projectId ?? '', params),
    queryFn: () => analyticsApi.getThroughput(workspaceId!, projectId!, params),
    enabled: Boolean(workspaceId) && Boolean(projectId) && isValidAnalyticsDateRange(params),
    retry: shouldRetryAnalyticsRequest,
  })
}

export function useCycleTimeQuery(
  workspaceId: string | null | undefined,
  projectId: string | null | undefined,
  params?: DateRangeAnalyticsParams,
) {
  return useQuery<CycleTimeResponse>({
    queryKey: analyticsKeys.cycleTime(workspaceId ?? '', projectId ?? '', params),
    queryFn: () => analyticsApi.getCycleTime(workspaceId!, projectId!, params),
    enabled: Boolean(workspaceId) && Boolean(projectId) && isValidAnalyticsDateRange(params),
    retry: shouldRetryAnalyticsRequest,
  })
}

export function useWorkloadQuery(
  workspaceId: string | null | undefined,
  projectId: string | null | undefined,
) {
  return useQuery<WorkloadResponse>({
    queryKey: analyticsKeys.workload(workspaceId ?? '', projectId ?? ''),
    queryFn: () => analyticsApi.getWorkload(workspaceId!, projectId!),
    enabled: Boolean(workspaceId) && Boolean(projectId),
    retry: shouldRetryAnalyticsRequest,
  })
}

export function useBottlenecksQuery(
  workspaceId: string | null | undefined,
  projectId: string | null | undefined,
  params?: BottleneckParams,
) {
  return useQuery<BottleneckResponse>({
    queryKey: analyticsKeys.bottlenecks(workspaceId ?? '', projectId ?? '', params),
    queryFn: () => analyticsApi.getBottlenecks(workspaceId!, projectId!, params),
    enabled: Boolean(workspaceId) && Boolean(projectId) && isValidBottleneckParams(params),
    retry: shouldRetryAnalyticsRequest,
  })
}
