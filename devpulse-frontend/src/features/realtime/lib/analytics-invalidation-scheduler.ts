import {
  invalidateProjectAnalyticsQueries,
  type AnalyticsQueryInvalidator,
} from '../../analytics/lib/analytics-query-keys.ts'

export const DEFAULT_ANALYTICS_INVALIDATION_DELAY_MS = 2500

export const ANALYTICS_RELEVANT_EVENT_TYPES: ReadonlySet<string> = new Set([
  'PROJECT_CREATED',
  'PROJECT_UPDATED',
  'PROJECT_STATUS_CHANGED',
  'PROJECT_DELETED',
  'ISSUE_CREATED',
  'ISSUE_UPDATED',
  'ISSUE_PRIORITY_CHANGED',
  'ISSUE_ASSIGNEE_CHANGED',
  'ISSUE_STATUS_CHANGED',
  'ISSUE_DELETED',
  'SPRINT_CREATED',
  'SPRINT_UPDATED',
  'SPRINT_STARTED',
  'SPRINT_COMPLETED',
  'SPRINT_DELETED',
  'SPRINT_ISSUE_ASSIGNED',
  'SPRINT_ISSUE_REMOVED',
])

export const QA_ANALYTICS_RELEVANT_EVENT_TYPES: ReadonlySet<string> = new Set([
  'DEFECT_CREATED',
  'DEFECT_UPDATED',
  'DEFECT_STATUS_CHANGED',
  'DEFECT_ASSIGNEE_CHANGED',
  'DEFECT_QA_OWNER_CHANGED',
  'DEFECT_DUPLICATED',
  'DEFECT_ARCHIVED',
  'DEFECT_RESTORED',
])

/**
 * Coalesces bursts of domain events per (workspaceId, projectId) and delays
 * analytics query invalidation slightly to account for asynchronous RabbitMQ
 * projection processing without polling.
 */
export class AnalyticsInvalidationScheduler {
  private readonly invalidator: AnalyticsQueryInvalidator
  private readonly delayMs: number
  private readonly timers = new Map<string, ReturnType<typeof setTimeout>>()

  constructor(
    invalidator: AnalyticsQueryInvalidator,
    delayMs = DEFAULT_ANALYTICS_INVALIDATION_DELAY_MS,
  ) {
    this.invalidator = invalidator
    this.delayMs = delayMs
  }

  schedule(workspaceId: string, projectId: string): void {
    const key = `${workspaceId}:${projectId}`
    const existing = this.timers.get(key)
    if (existing !== undefined) {
      clearTimeout(existing)
    }

    const timer = setTimeout(() => {
      this.timers.delete(key)
      void invalidateProjectAnalyticsQueries(this.invalidator, workspaceId, projectId)
    }, this.delayMs)

    this.timers.set(key, timer)
  }

  scheduleQa(workspaceId: string): void {
    const key = `qa:${workspaceId}`
    const existing = this.timers.get(key)
    if (existing !== undefined) {
      clearTimeout(existing)
    }

    const timer = setTimeout(() => {
      this.timers.delete(key)
      void this.invalidator.invalidateQueries({
        queryKey: ['qa-analytics', workspaceId],
      })
    }, this.delayMs)

    this.timers.set(key, timer)
  }

  cancelProject(workspaceId: string, projectId: string): void {
    const key = `${workspaceId}:${projectId}`
    const existing = this.timers.get(key)
    if (existing !== undefined) {
      clearTimeout(existing)
      this.timers.delete(key)
    }
  }

  cancelAll(): void {
    for (const timer of this.timers.values()) {
      clearTimeout(timer)
    }
    this.timers.clear()
  }

  getPendingCount(): number {
    return this.timers.size
  }
}
