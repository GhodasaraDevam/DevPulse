import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import {
  buildIssueAttachmentListQueryParams,
  issueAttachmentApi,
} from '@/features/issues/api/issue-attachment-api'
import {
  issueActivityKeys,
  issueAttachmentKeys,
} from '@/features/issues/lib/issue-query-keys'
import type { IssueAttachmentListParams } from '@/types/issue'

export function useIssueAttachmentsQuery(
  workspaceId: string | null | undefined,
  projectId: string | null | undefined,
  issueId: string | null | undefined,
  params: IssueAttachmentListParams = {},
) {
  const normalizedParams = buildIssueAttachmentListQueryParams(params)
  return useQuery({
    queryKey: issueAttachmentKeys.list(
      workspaceId ?? '',
      projectId ?? '',
      issueId ?? '',
      normalizedParams,
    ),
    queryFn: () =>
      issueAttachmentApi.listAttachments(
        workspaceId!,
        projectId!,
        issueId!,
        normalizedParams,
      ),
    enabled: Boolean(workspaceId) && Boolean(projectId) && Boolean(issueId),
  })
}

export function useUploadIssueAttachmentMutation(
  workspaceId: string,
  projectId: string,
  issueId: string,
) {
  const queryClient = useQueryClient()

  return useMutation({
    mutationFn: (file: File) =>
      issueAttachmentApi.uploadAttachment(workspaceId, projectId, issueId, file),
    onSuccess: async () => {
      await Promise.all([
        queryClient.invalidateQueries({
          queryKey: issueAttachmentKeys.issueAll(workspaceId, projectId, issueId),
        }),
        queryClient.invalidateQueries({
          queryKey: issueActivityKeys.issueAll(workspaceId, projectId, issueId),
        }),
      ])
    },
  })
}

export function useDeleteIssueAttachmentMutation(
  workspaceId: string,
  projectId: string,
  issueId: string,
) {
  const queryClient = useQueryClient()

  return useMutation({
    mutationFn: (attachmentId: string) =>
      issueAttachmentApi.deleteAttachment(workspaceId, projectId, issueId, attachmentId),
    onSuccess: async () => {
      await Promise.all([
        queryClient.invalidateQueries({
          queryKey: issueAttachmentKeys.issueAll(workspaceId, projectId, issueId),
        }),
        queryClient.invalidateQueries({
          queryKey: issueActivityKeys.issueAll(workspaceId, projectId, issueId),
        }),
      ])
    },
  })
}
