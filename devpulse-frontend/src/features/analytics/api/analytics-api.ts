import { analyticsClient } from '../../../api/analyticsClient.ts'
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

function buildProjectAnalyticsPath(
  workspaceId: string,
  projectId: string,
  metric: string,
): string {
  return `/api/v1/analytics/workspaces/${encodeURIComponent(workspaceId)}/projects/${encodeURIComponent(projectId)}/${metric}`
}

function compactParams<T extends object>(params?: T): Partial<T> | undefined {
  if (!params) {
    return undefined
  }
  const entries = Object.entries(params as Record<string, unknown>).filter(
    ([, value]) => value !== undefined,
  )
  if (entries.length === 0) {
    return undefined
  }
  return Object.fromEntries(entries) as Partial<T>
}

export async function getVelocity(
  workspaceId: string,
  projectId: string,
): Promise<VelocityResponse> {
  const response = await analyticsClient.get<VelocityResponse>(
    buildProjectAnalyticsPath(workspaceId, projectId, 'velocity'),
  )
  return response.data
}

export async function getBurndown(
  workspaceId: string,
  projectId: string,
  params?: BurndownParams,
): Promise<BurndownResponse> {
  const queryParams = compactParams(params)
  const response = await analyticsClient.get<BurndownResponse>(
    buildProjectAnalyticsPath(workspaceId, projectId, 'burndown'),
    queryParams ? { params: queryParams } : undefined,
  )
  return response.data
}

export async function getThroughput(
  workspaceId: string,
  projectId: string,
  params?: DateRangeAnalyticsParams,
): Promise<ThroughputResponse> {
  const queryParams = compactParams(params)
  const response = await analyticsClient.get<ThroughputResponse>(
    buildProjectAnalyticsPath(workspaceId, projectId, 'throughput'),
    queryParams ? { params: queryParams } : undefined,
  )
  return response.data
}

export async function getCycleTime(
  workspaceId: string,
  projectId: string,
  params?: DateRangeAnalyticsParams,
): Promise<CycleTimeResponse> {
  const queryParams = compactParams(params)
  const response = await analyticsClient.get<CycleTimeResponse>(
    buildProjectAnalyticsPath(workspaceId, projectId, 'cycle-time'),
    queryParams ? { params: queryParams } : undefined,
  )
  return response.data
}

export async function getWorkload(
  workspaceId: string,
  projectId: string,
): Promise<WorkloadResponse> {
  const response = await analyticsClient.get<WorkloadResponse>(
    buildProjectAnalyticsPath(workspaceId, projectId, 'workload'),
  )
  return response.data
}

export async function getBottlenecks(
  workspaceId: string,
  projectId: string,
  params?: BottleneckParams,
): Promise<BottleneckResponse> {
  const queryParams = compactParams(params)
  const response = await analyticsClient.get<BottleneckResponse>(
    buildProjectAnalyticsPath(workspaceId, projectId, 'bottlenecks'),
    queryParams ? { params: queryParams } : undefined,
  )
  return response.data
}

export const analyticsApi = {
  getVelocity,
  getBurndown,
  getThroughput,
  getCycleTime,
  getWorkload,
  getBottlenecks,
}
