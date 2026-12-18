import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import axios from 'axios'
import { buildIssueListQueryParams, issueApi } from '@/features/issues/api/issue-api'
import {
  buildIssueActivityListQueryParams,
  issueActivityApi,
} from '@/features/issues/api/issue-activity-api'
import {
  buildIssueCommentListQueryParams,
  issueCommentApi,
} from '@/features/issues/api/issue-comment-api'
import {
  issueActivityKeys,
  issueCommentKeys,
  issueKeys,
} from '@/features/issues/lib/issue-query-keys'
import type {
  CreateIssueCommentRequest,
  CreateIssueRequest,
  IssueActivityListParams,
  IssueActivityPageResponse,
  IssueCommentListParams,
  IssueCommentPageResponse,
  IssueListParams,
  IssuePageResponse,
  IssueResponse,
  UpdateIssueCommentRequest,
  UpdateIssueRequest,
  UpdateIssueStatusRequest,
} from '@/types/issue'

export { issueActivityKeys, issueCommentKeys, issueKeys }

function shouldRetryIssueRequest(failureCount: number, error: unknown): boolean {
  if (axios.isAxiosError(error)) {
    const status = error.response?.status
    if (status === 400 || status === 401 || status === 403 || status === 404) {
      return false
    }
  }
  return failureCount < 1
}

export function useIssuesQuery(
  workspaceId: string | null | undefined,
  projectId: string | null | undefined,
  params: IssueListParams = {},
) {
  const normalizedParams = buildIssueListQueryParams(params)

  return useQuery<IssuePageResponse>({
    queryKey: issueKeys.list(workspaceId ?? '', projectId ?? '', normalizedParams),
    queryFn: () => issueApi.list(workspaceId!, projectId!, params),
    enabled: Boolean(workspaceId) && Boolean(projectId),
    retry: shouldRetryIssueRequest,
  })
}

export function useIssueQuery(
  workspaceId: string | null | undefined,
  projectId: string | null | undefined,
  issueId: string | null | undefined,
) {
  return useQuery<IssueResponse>({
    queryKey: issueKeys.detail(workspaceId ?? '', projectId ?? '', issueId ?? ''),
    queryFn: () => issueApi.get(workspaceId!, projectId!, issueId!),
    enabled: Boolean(workspaceId) && Boolean(projectId) && Boolean(issueId),
    retry: shouldRetryIssueRequest,
  })
}

export function useCreateIssueMutation(workspaceId: string, projectId: string) {
  const queryClient = useQueryClient()

  return useMutation({
    mutationFn: (data: CreateIssueRequest) => issueApi.create(workspaceId, projectId, data),
    onSuccess: async () => {
      await queryClient.invalidateQueries({
        queryKey: issueKeys.projectAll(workspaceId, projectId),
      })
    },
  })
}

export function useUpdateIssueMutation(workspaceId: string, projectId: string, issueId: string) {
  const queryClient = useQueryClient()

  return useMutation({
    mutationFn: (data: UpdateIssueRequest) =>
      issueApi.update(workspaceId, projectId, issueId, data),
    onSuccess: async (updatedIssue) => {
      queryClient.setQueryData(issueKeys.detail(workspaceId, projectId, issueId), updatedIssue)
      await queryClient.invalidateQueries({
        queryKey: issueKeys.lists(workspaceId, projectId),
      })
    },
  })
}

export function useUpdateIssueStatusMutation(
  workspaceId: string,
  projectId: string,
  issueId: string,
) {
  const queryClient = useQueryClient()

  return useMutation({
    mutationFn: (data: UpdateIssueStatusRequest) =>
      issueApi.updateStatus(workspaceId, projectId, issueId, data),
    onSuccess: async (updatedIssue) => {
      queryClient.setQueryData(issueKeys.detail(workspaceId, projectId, issueId), updatedIssue)
      await queryClient.invalidateQueries({
        queryKey: issueKeys.lists(workspaceId, projectId),
      })
    },
  })
}

export function useIssueCommentsQuery(
  workspaceId: string | null | undefined,
  projectId: string | null | undefined,
  issueId: string | null | undefined,
  params: IssueCommentListParams = {},
) {
  const normalizedParams = buildIssueCommentListQueryParams(params)

  return useQuery<IssueCommentPageResponse>({
    queryKey: issueCommentKeys.list(
      workspaceId ?? '',
      projectId ?? '',
      issueId ?? '',
      normalizedParams,
    ),
    queryFn: () => issueCommentApi.listComments(workspaceId!, projectId!, issueId!, params),
    enabled: Boolean(workspaceId) && Boolean(projectId) && Boolean(issueId),
    retry: shouldRetryIssueRequest,
  })
}

export function useCreateCommentMutation(
  workspaceId: string,
  projectId: string,
  issueId: string,
) {
  const queryClient = useQueryClient()

  return useMutation({
    mutationFn: (request: CreateIssueCommentRequest) =>
      issueCommentApi.createComment(workspaceId, projectId, issueId, request),
    onSuccess: async () => {
      await Promise.all([
        queryClient.invalidateQueries({
          queryKey: issueCommentKeys.issueAll(workspaceId, projectId, issueId),
        }),
        queryClient.invalidateQueries({
          queryKey: issueActivityKeys.issueAll(workspaceId, projectId, issueId),
        }),
      ])
    },
  })
}

export function useUpdateCommentMutation(
  workspaceId: string,
  projectId: string,
  issueId: string,
) {
  const queryClient = useQueryClient()

  return useMutation({
    mutationFn: ({
      commentId,
      request,
    }: {
      commentId: string
      request: UpdateIssueCommentRequest
    }) => issueCommentApi.updateComment(workspaceId, projectId, issueId, commentId, request),
    onSuccess: async () => {
      await Promise.all([
        queryClient.invalidateQueries({
          queryKey: issueCommentKeys.issueAll(workspaceId, projectId, issueId),
        }),
        queryClient.invalidateQueries({
          queryKey: issueActivityKeys.issueAll(workspaceId, projectId, issueId),
        }),
      ])
    },
  })
}

export function useDeleteCommentMutation(
  workspaceId: string,
  projectId: string,
  issueId: string,
) {
  const queryClient = useQueryClient()

  return useMutation({
    mutationFn: (commentId: string) =>
      issueCommentApi.deleteComment(workspaceId, projectId, issueId, commentId),
    onSuccess: async () => {
      await Promise.all([
        queryClient.invalidateQueries({
          queryKey: issueCommentKeys.issueAll(workspaceId, projectId, issueId),
        }),
        queryClient.invalidateQueries({
          queryKey: issueActivityKeys.issueAll(workspaceId, projectId, issueId),
        }),
      ])
    },
  })
}

export function useIssueActivitiesQuery(
  workspaceId: string | null | undefined,
  projectId: string | null | undefined,
  issueId: string | null | undefined,
  params: IssueActivityListParams = {},
) {
  const normalizedParams = buildIssueActivityListQueryParams(params)

  return useQuery<IssueActivityPageResponse>({
    queryKey: issueActivityKeys.list(
      workspaceId ?? '',
      projectId ?? '',
      issueId ?? '',
      normalizedParams,
    ),
    queryFn: () => issueActivityApi.listActivities(workspaceId!, projectId!, issueId!, params),
    enabled: Boolean(workspaceId) && Boolean(projectId) && Boolean(issueId),
    retry: shouldRetryIssueRequest,
  })
}
