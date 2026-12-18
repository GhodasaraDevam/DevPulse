import { classifyAnalyticsError, type AnalyticsErrorKind } from './analytics-errors.ts'
import { resolveAssigneeDisplayName } from './member-lookup.ts'
import type { BottleneckParams, WorkloadResponse } from '../../../types/analytics.ts'
import type { WorkspaceMemberResponse } from '../../../types/workspace.ts'

export interface AnalyticsErrorPresentation {
  kind: AnalyticsErrorKind
  status: number | null
  title: string
  description: string
  canRetry: boolean
}

export function getAnalyticsErrorPresentation(
  error: unknown,
  context: 'project' | 'burndown' | 'metric' = 'metric',
): AnalyticsErrorPresentation {
  const classified = classifyAnalyticsError(error)

  switch (classified.kind) {
    case 'unauthorized':
      return {
        kind: classified.kind,
        status: classified.status,
        title: 'Authentication required',
        description:
          classified.detail ?? 'Your session has expired or is invalid. Please sign in again.',
        canRetry: false,
      }
    case 'forbidden':
      return {
        kind: classified.kind,
        status: classified.status,
        title: 'Access denied',
        description:
          classified.detail ?? 'You do not have permission to view analytics for this workspace.',
        canRetry: false,
      }
    case 'not_found': {
      const detailLower = classified.detail?.toLowerCase() ?? ''
      if (context === 'burndown' && detailLower.includes('sprint')) {
        return {
          kind: classified.kind,
          status: classified.status,
          title: 'Sprint not found in analytics',
          description:
            'The selected sprint was not found in the analytics projection. Create a sprint or wait for sprint events to synchronize.',
          canRetry: false,
        }
      }
      return {
        kind: classified.kind,
        status: classified.status,
        title: 'Analytics projection unavailable',
        description:
          'This project does not have an analytics projection yet. Projects created before event synchronization may not appear because historical backfill is not implemented.',
        canRetry: false,
      }
    }
    case 'validation_error':
      return {
        kind: classified.kind,
        status: classified.status,
        title: 'Invalid filter parameters',
        description: classified.detail ?? 'Please check the selected date range or threshold values.',
        canRetry: false,
      }
    case 'service_unavailable':
      return {
        kind: classified.kind,
        status: classified.status,
        title: 'Analytics service unavailable',
        description:
          classified.detail ??
          'The analytics service or its authorization dependency is temporarily unavailable.',
        canRetry: true,
      }
    case 'network_error':
      return {
        kind: classified.kind,
        status: null,
        title: 'Unable to reach analytics service',
        description:
          'A network error occurred while contacting the analytics service. Check your connection and try again.',
        canRetry: true,
      }
    default:
      return {
        kind: classified.kind,
        status: classified.status,
        title: 'Unable to load analytics',
        description: classified.detail ?? classified.message,
        canRetry: true,
      }
  }
}

export function formatHours(hours: number | null | undefined): string {
  if (hours === null || hours === undefined || !Number.isFinite(hours)) {
    return '—'
  }
  return `${hours.toFixed(1)}h`
}

export function formatPercentage(rate: number): string {
  if (!Number.isFinite(rate)) {
    return '0%'
  }
  return `${Math.round(rate * 1000) / 10}%`
}

export function formatAnalyticsDate(value: string | null | undefined): string {
  if (!value) {
    return '—'
  }
  const datePart = value.slice(0, 10)
  return datePart || value
}

export interface WorkloadChartRow {
  key: string
  assigneeLabel: string
  openIssues: number
  closedIssues: number
  totalIssues: number
  byStatus: Record<string, number>
  byPriority: Record<string, number>
}

export function buildWorkloadChartData(
  data: WorkloadResponse,
  memberMap: ReadonlyMap<string, WorkspaceMemberResponse>,
): WorkloadChartRow[] {
  const rows: WorkloadChartRow[] = data.members.map((member) => ({
    key: member.assignee_id ?? 'unknown',
    assigneeLabel: resolveAssigneeDisplayName(memberMap, member.assignee_id),
    openIssues: member.open_issues,
    closedIssues: Math.max(0, member.total_issues - member.open_issues),
    totalIssues: member.total_issues,
    byStatus: member.by_status,
    byPriority: member.by_priority,
  }))

  if (data.unassigned) {
    rows.push({
      key: 'unassigned',
      assigneeLabel: 'Unassigned',
      openIssues: data.unassigned.open_issues,
      closedIssues: Math.max(0, data.unassigned.total_issues - data.unassigned.open_issues),
      totalIssues: data.unassigned.total_issues,
      byStatus: data.unassigned.by_status,
      byPriority: data.unassigned.by_priority,
    })
  }

  return rows
}

export interface ThresholdFormValues {
  inProgressHours: string
  inReviewHours: string
  todoHours: string
  defaultHours: string
}

export function parseBottleneckThresholds(
  values: ThresholdFormValues,
): { params: BottleneckParams; error: string | null } {
  const fields: Array<{ key: keyof BottleneckParams; label: string; raw: string }> = [
    { key: 'in_progress_hours', label: 'In Progress', raw: values.inProgressHours },
    { key: 'in_review_hours', label: 'In Review', raw: values.inReviewHours },
    { key: 'todo_hours', label: 'To Do', raw: values.todoHours },
    { key: 'default_hours', label: 'Default', raw: values.defaultHours },
  ]

  const params: BottleneckParams = {}
  for (const field of fields) {
    const trimmed = field.raw.trim()
    if (!trimmed) {
      continue
    }
    const parsed = Number(trimmed)
    if (!Number.isFinite(parsed) || parsed <= 0) {
      return {
        params: {},
        error: `${field.label} threshold must be a positive number of hours.`,
      }
    }
    params[field.key] = parsed
  }

  return { params, error: null }
}
