import type {
  BottleneckParams,
  BurndownParams,
  DateRangeAnalyticsParams,
} from '../../../types/analytics.ts'

export interface AnalyticsQueryInvalidator {
  invalidateQueries: (filters: { queryKey: readonly unknown[] }) => Promise<void> | void
}

export const analyticsKeys = {
  all: (workspaceId: string, projectId: string) =>
    ['workspaces', workspaceId, 'projects', projectId, 'analytics'] as const,

  velocity: (workspaceId: string, projectId: string) =>
    ['workspaces', workspaceId, 'projects', projectId, 'analytics', 'velocity'] as const,

  burndown: (workspaceId: string, projectId: string, params?: BurndownParams) =>
    [
      'workspaces',
      workspaceId,
      'projects',
      projectId,
      'analytics',
      'burndown',
      { sprint_id: params?.sprint_id ?? null },
    ] as const,

  throughput: (workspaceId: string, projectId: string, params?: DateRangeAnalyticsParams) =>
    [
      'workspaces',
      workspaceId,
      'projects',
      projectId,
      'analytics',
      'throughput',
      {
        start_date: params?.start_date ?? null,
        end_date: params?.end_date ?? null,
      },
    ] as const,

  cycleTime: (workspaceId: string, projectId: string, params?: DateRangeAnalyticsParams) =>
    [
      'workspaces',
      workspaceId,
      'projects',
      projectId,
      'analytics',
      'cycle-time',
      {
        start_date: params?.start_date ?? null,
        end_date: params?.end_date ?? null,
      },
    ] as const,

  workload: (workspaceId: string, projectId: string) =>
    ['workspaces', workspaceId, 'projects', projectId, 'analytics', 'workload'] as const,

  bottlenecks: (workspaceId: string, projectId: string, params?: BottleneckParams) =>
    [
      'workspaces',
      workspaceId,
      'projects',
      projectId,
      'analytics',
      'bottlenecks',
      {
        in_progress_hours: params?.in_progress_hours ?? null,
        in_review_hours: params?.in_review_hours ?? null,
        todo_hours: params?.todo_hours ?? null,
        default_hours: params?.default_hours ?? null,
      },
    ] as const,
}

export async function invalidateProjectAnalyticsQueries(
  invalidator: AnalyticsQueryInvalidator,
  workspaceId: string,
  projectId: string,
): Promise<void> {
  await invalidator.invalidateQueries({
    queryKey: analyticsKeys.all(workspaceId, projectId),
  })
}
