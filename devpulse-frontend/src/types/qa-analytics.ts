export interface DefectResolutionTimeStats {
  resolved_count: number
  average_hours: number | null
  median_hours: number | null
  min_hours: number | null
  max_hours: number | null
}

export interface DefectTrendPoint {
  date: string
  created_count: number
  resolved_count: number
  closed_count: number
}

export interface QaOwnerWorkloadItem {
  qa_owner_id: string | null
  total_defects: number
  open_defects: number
  pending_qa_review: number
  awaiting_verification: number
}

export interface QaDefectSummaryResponse {
  workspace_id: string
  project_id: string | null
  as_of: string
  total_defects: number
  open_defects: number
  resolved_or_closed_defects: number
  by_status: Record<string, number>
  by_severity: Record<string, number>
  by_priority: Record<string, number>
  aging_buckets: Record<string, number>
  reopened_defects_count: number
  total_reopen_events: number
  reopen_rate: number
  resolution_time: DefectResolutionTimeStats
  verification_backlog_count: number
  pending_qa_review_count: number
}

export interface QaDefectTrendsResponse {
  workspace_id: string
  project_id: string | null
  start_date: string
  end_date: string
  total_created: number
  total_resolved: number
  total_closed: number
  points: DefectTrendPoint[]
}

export interface QaWorkloadResponse {
  workspace_id: string
  project_id: string | null
  total_verification_backlog: number
  total_pending_qa_review: number
  unassigned_qa_count: number
  members: QaOwnerWorkloadItem[]
}
