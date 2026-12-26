import type { DefectListParams, EvidenceCategory } from '@/types/defect'

export const defectKeys = {
  all: ['defects'] as const,
  lists: (workspaceId: string) => ['defects', workspaceId, 'list'] as const,
  list: (workspaceId: string, params: DefectListParams) =>
    ['defects', workspaceId, 'list', params] as const,
  detail: (workspaceId: string, defectId: string) =>
    ['defects', workspaceId, 'detail', defectId] as const,
  links: (workspaceId: string, defectId: string) =>
    ['defects', workspaceId, 'links', defectId] as const,
  comments: (workspaceId: string, defectId: string, page: number) =>
    ['defects', workspaceId, 'comments', defectId, page] as const,
  attachments: (
    workspaceId: string,
    defectId: string,
    category: EvidenceCategory | 'ALL',
    page: number,
  ) => ['defects', workspaceId, 'attachments', defectId, category, page] as const,
  activities: (workspaceId: string, defectId: string, page: number) =>
    ['defects', workspaceId, 'activities', defectId, page] as const,
}

export const qaAnalyticsKeys = {
  summary: (workspaceId: string, projectId?: string) =>
    ['qa-analytics', workspaceId, 'summary', projectId ?? 'all'] as const,
  trends: (workspaceId: string, projectId?: string, startDate?: string, endDate?: string) =>
    ['qa-analytics', workspaceId, 'trends', projectId ?? 'all', startDate ?? '', endDate ?? ''] as const,
  workload: (workspaceId: string, projectId?: string) =>
    ['qa-analytics', workspaceId, 'workload', projectId ?? 'all'] as const,
}
