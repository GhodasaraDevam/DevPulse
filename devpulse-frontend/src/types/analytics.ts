import type { IssuePriority, IssueStatus } from './issue.ts'
import type { SprintStatus } from './sprint.ts'

export type AnalyticsUnit = 'issue_count'

export interface SprintVelocityItem {
  sprint_id: string
  sprint_name: string | null
  status: SprintStatus | (string & {}) | null
  start_date: string | null
  end_date: string | null
  total_assigned_issues: number
  completed_issues: number
  cancelled_issues: number
  incomplete_issues: number
  completion_rate: number
}

export interface VelocityResponse {
  workspace_id: string
  project_id: string
  unit: AnalyticsUnit
  completed_sprint_count: number
  average_velocity: number
  sprints: SprintVelocityItem[]
  limitations: string[]
}

export interface BurndownPoint {
  date: string
  ideal_remaining: number
  actual_remaining: number | null
  completed_count: number
  cancelled_count: number
  scope_count: number
  scope_added: number
  scope_removed: number
  incomplete_history_count: number
  is_future: boolean
}

export interface BurndownResponse {
  workspace_id: string
  project_id: string
  sprint_id: string
  sprint_name: string | null
  sprint_status: SprintStatus | (string & {}) | null
  start_date: string | null
  end_date: string | null
  unit: AnalyticsUnit
  has_incomplete_history: boolean
  points: BurndownPoint[]
  limitations: string[]
}

export interface ThroughputPoint {
  date: string
  completed_count: number
}

export interface ThroughputResponse {
  workspace_id: string
  project_id: string
  start_date: string
  end_date: string
  total_completed: number
  daily: ThroughputPoint[]
  limitations: string[]
}

export interface IssueCycleTimeItem {
  issue_id: string
  issue_key: string | null
  title: string | null
  started_at: string
  completed_at: string
  cycle_time_hours: number
}

export interface CycleTimeResponse {
  workspace_id: string
  project_id: string
  start_date: string | null
  end_date: string | null
  completed_cycles_count: number
  excluded_incomplete_count: number
  average_hours: number | null
  median_hours: number | null
  p90_hours: number | null
  min_hours: number | null
  max_hours: number | null
  issues: IssueCycleTimeItem[]
  limitations: string[]
}

export interface MemberWorkloadItem {
  assignee_id: string | null
  total_issues: number
  open_issues: number
  by_status: Record<string, number>
  by_priority: Record<string, number>
}

export interface WorkloadResponse {
  workspace_id: string
  project_id: string
  total_issues: number
  members: MemberWorkloadItem[]
  unassigned: MemberWorkloadItem | null
  limitations: string[]
}

export interface BottleneckItem {
  issue_id: string
  issue_key: string | null
  title: string | null
  status: IssueStatus | (string & {})
  priority: IssuePriority | (string & {}) | null
  assignee_id: string | null
  entered_status_at: string
  hours_in_status: number
  threshold_hours: number
  excess_hours: number
  reason: string
}

export interface BottleneckResponse {
  workspace_id: string
  project_id: string
  as_of: string
  flagged_count: number
  evaluated_count: number
  excluded_incomplete_count: number
  bottlenecks: BottleneckItem[]
  limitations: string[]
}

export interface BurndownParams {
  sprint_id?: string
}

export interface DateRangeAnalyticsParams {
  start_date?: string
  end_date?: string
}

export interface BottleneckParams {
  in_progress_hours?: number
  in_review_hours?: number
  todo_hours?: number
  default_hours?: number
}
