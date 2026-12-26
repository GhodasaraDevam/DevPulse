import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { defectApi } from '../api/defect-api'
import { defectKeys, qaAnalyticsKeys } from '../lib/defect-query-keys'
import type {
  ArchiveDefectRequest,
  AssignDefectRequest,
  CreateDefectLinkRequest,
  CreateDefectRequest,
  DefectActivityType,
  DefectBulkActionRequest,
  DefectListParams,
  DefectTransitionRequest,
  EvidenceCategory,
  UpdateDefectRequest,
} from '@/types/defect'

export function useDefectsQuery(workspaceId: string | undefined, params: DefectListParams) {
  return useQuery({
    queryKey: defectKeys.list(workspaceId ?? '', params),
    queryFn: () => defectApi.list(workspaceId!, params),
    enabled: Boolean(workspaceId),
    placeholderData: (prev) => prev,
  })
}

export function useDefectDetailQuery(workspaceId: string | undefined, defectId: string | undefined) {
  return useQuery({
    queryKey: defectKeys.detail(workspaceId ?? '', defectId ?? ''),
    queryFn: () => defectApi.getByWorkspace(workspaceId!, defectId!),
    enabled: Boolean(workspaceId && defectId),
  })
}

export function useDefectLinksQuery(
  workspaceId: string | undefined,
  projectId: string | undefined,
  defectId: string | undefined,
) {
  return useQuery({
    queryKey: defectKeys.links(workspaceId ?? '', defectId ?? ''),
    queryFn: () => defectApi.listLinks(workspaceId!, projectId!, defectId!),
    enabled: Boolean(workspaceId && projectId && defectId),
  })
}

export function useDefectCommentsQuery(
  workspaceId: string | undefined,
  projectId: string | undefined,
  defectId: string | undefined,
  page = 0,
) {
  return useQuery({
    queryKey: defectKeys.comments(workspaceId ?? '', defectId ?? '', page),
    queryFn: () => defectApi.listComments(workspaceId!, projectId!, defectId!, page, 20),
    enabled: Boolean(workspaceId && projectId && defectId),
  })
}

export function useDefectAttachmentsQuery(
  workspaceId: string | undefined,
  projectId: string | undefined,
  defectId: string | undefined,
  category: EvidenceCategory | 'ALL' = 'ALL',
  page = 0,
) {
  return useQuery({
    queryKey: defectKeys.attachments(workspaceId ?? '', defectId ?? '', category, page),
    queryFn: () =>
      defectApi.listAttachments(
        workspaceId!,
        projectId!,
        defectId!,
        category === 'ALL' ? undefined : category,
        page,
        20,
      ),
    enabled: Boolean(workspaceId && projectId && defectId),
  })
}

export function useDefectActivitiesQuery(
  workspaceId: string | undefined,
  projectId: string | undefined,
  defectId: string | undefined,
  params: { activityType?: DefectActivityType; fieldName?: string; page?: number } = {},
) {
  return useQuery({
    queryKey: defectKeys.activities(workspaceId ?? '', defectId ?? '', params.page ?? 0),
    queryFn: () => defectApi.listActivities(workspaceId!, projectId!, defectId!, params),
    enabled: Boolean(workspaceId && projectId && defectId),
  })
}

export function useCreateDefectMutation(workspaceId: string) {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: ({ projectId, payload }: { projectId: string; payload: CreateDefectRequest }) =>
      defectApi.create(workspaceId, projectId, payload),
    onSuccess: () => {
      void qc.invalidateQueries({ queryKey: defectKeys.lists(workspaceId) })
      void qc.invalidateQueries({ queryKey: qaAnalyticsKeys.summary(workspaceId) })
    },
  })
}

export function useUpdateDefectMutation(workspaceId: string, projectId: string, defectId: string) {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (payload: UpdateDefectRequest) =>
      defectApi.update(workspaceId, projectId, defectId, payload),
    onSuccess: () => {
      void qc.invalidateQueries({ queryKey: defectKeys.detail(workspaceId, defectId) })
      void qc.invalidateQueries({ queryKey: defectKeys.lists(workspaceId) })
      void qc.invalidateQueries({ queryKey: ['defects', workspaceId, 'activities', defectId] })
    },
  })
}

export function useAssignDefectMutation(workspaceId: string, projectId: string, defectId: string) {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (payload: AssignDefectRequest) =>
      defectApi.assign(workspaceId, projectId, defectId, payload),
    onSuccess: () => {
      void qc.invalidateQueries({ queryKey: defectKeys.detail(workspaceId, defectId) })
      void qc.invalidateQueries({ queryKey: defectKeys.lists(workspaceId) })
      void qc.invalidateQueries({ queryKey: ['defects', workspaceId, 'activities', defectId] })
    },
  })
}

export function useTransitionDefectMutation(
  workspaceId: string,
  projectId: string,
  defectId: string,
) {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (payload: DefectTransitionRequest) =>
      defectApi.transition(workspaceId, projectId, defectId, payload),
    onSuccess: () => {
      void qc.invalidateQueries({ queryKey: defectKeys.detail(workspaceId, defectId) })
      void qc.invalidateQueries({ queryKey: defectKeys.lists(workspaceId) })
      void qc.invalidateQueries({ queryKey: defectKeys.links(workspaceId, defectId) })
      void qc.invalidateQueries({ queryKey: ['defects', workspaceId, 'activities', defectId] })
      void qc.invalidateQueries({ queryKey: ['qa-analytics', workspaceId] })
    },
  })
}

export function useArchiveDefectMutation(workspaceId: string, projectId: string, defectId: string) {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: ({ restore, payload }: { restore: boolean; payload: ArchiveDefectRequest }) =>
      restore
        ? defectApi.restore(workspaceId, projectId, defectId, payload)
        : defectApi.archive(workspaceId, projectId, defectId, payload),
    onSuccess: () => {
      void qc.invalidateQueries({ queryKey: defectKeys.detail(workspaceId, defectId) })
      void qc.invalidateQueries({ queryKey: defectKeys.lists(workspaceId) })
      void qc.invalidateQueries({ queryKey: ['defects', workspaceId, 'activities', defectId] })
    },
  })
}

export function useBulkDefectMutation(workspaceId: string) {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (payload: DefectBulkActionRequest) => defectApi.bulkAction(workspaceId, payload),
    onSuccess: () => {
      void qc.invalidateQueries({ queryKey: defectKeys.lists(workspaceId) })
      void qc.invalidateQueries({ queryKey: ['qa-analytics', workspaceId] })
    },
  })
}

export function useDefectLinkMutations(workspaceId: string, projectId: string, defectId: string) {
  const qc = useQueryClient()
  const invalidate = () => {
    void qc.invalidateQueries({ queryKey: defectKeys.links(workspaceId, defectId) })
    void qc.invalidateQueries({ queryKey: ['defects', workspaceId, 'activities', defectId] })
  }
  const createLink = useMutation({
    mutationFn: (payload: CreateDefectLinkRequest) =>
      defectApi.createLink(workspaceId, projectId, defectId, payload),
    onSuccess: invalidate,
  })
  const deleteLink = useMutation({
    mutationFn: (linkId: string) => defectApi.deleteLink(workspaceId, projectId, defectId, linkId),
    onSuccess: invalidate,
  })
  return { createLink, deleteLink }
}
