import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import axios from 'axios'
import {
  buildSprintIssueListQueryParams,
  buildSprintListQueryParams,
  sprintApi,
} from '@/features/sprints/api/sprint-api'
import { fetchAllAssignedSprintIssueIds } from '@/features/sprints/lib/sprint-issue-discovery'
import {
  getSprintIssueMutationInvalidationKeys,
  getSprintMutationInvalidationKeys,
  invalidateSprintQueries,
  sprintKeys,
} from '@/features/sprints/lib/sprint-query-keys'
import type { IssuePageResponse } from '@/types/issue'
import type {
  CreateSprintRequest,
  SprintIssueListParams,
  SprintListParams,
  SprintPageResponse,
  UpdateSprintRequest,
} from '@/types/sprint'

export { sprintKeys }

function shouldRetrySprintRequest(failureCount: number, error: unknown): boolean {
  if (axios.isAxiosError(error)) {
    const status = error.response?.status
    if (status === 400 || status === 401 || status === 403 || status === 404 || status === 409) {
      return false
    }
  }
  return failureCount < 1
}

export function useSprintsQuery(
  workspaceId: string | null | undefined,
  projectId: string | null | undefined,
  params: SprintListParams = {},
) {
  const normalizedParams = buildSprintListQueryParams(params)

  return useQuery<SprintPageResponse>({
    queryKey: sprintKeys.list(workspaceId ?? '', projectId ?? '', normalizedParams),
    queryFn: () => sprintApi.list(workspaceId!, projectId!, params),
    enabled: Boolean(workspaceId) && Boolean(projectId),
    retry: shouldRetrySprintRequest,
  })
}

export function useCreateSprintMutation(workspaceId: string, projectId: string) {
  const queryClient = useQueryClient()

  return useMutation({
    mutationFn: (payload: CreateSprintRequest) => sprintApi.create(workspaceId, projectId, payload),
    onSuccess: async (created) => {
      await invalidateSprintQueries(
        queryClient,
        getSprintMutationInvalidationKeys(workspaceId, projectId, created.id),
      )
    },
  })
}

export function useUpdateSprintMutation(workspaceId: string, projectId: string) {
  const queryClient = useQueryClient()

  return useMutation({
    mutationFn: ({ sprintId, payload }: { sprintId: string; payload: UpdateSprintRequest }) =>
      sprintApi.update(workspaceId, projectId, sprintId, payload),
    onSuccess: async (updated) => {
      await invalidateSprintQueries(
        queryClient,
        getSprintMutationInvalidationKeys(workspaceId, projectId, updated.id),
      )
    },
  })
}

export function useStartSprintMutation(workspaceId: string, projectId: string) {
  const queryClient = useQueryClient()

  return useMutation({
    mutationFn: (sprintId: string) => sprintApi.start(workspaceId, projectId, sprintId),
    onSuccess: async (updated) => {
      await invalidateSprintQueries(
        queryClient,
        getSprintMutationInvalidationKeys(workspaceId, projectId, updated.id),
      )
    },
    onError: async (error, sprintId) => {
      if (axios.isAxiosError(error) && error.response?.status === 409) {
        await invalidateSprintQueries(
          queryClient,
          getSprintMutationInvalidationKeys(workspaceId, projectId, sprintId),
        )
      }
    },
  })
}

export function useCompleteSprintMutation(workspaceId: string, projectId: string) {
  const queryClient = useQueryClient()

  return useMutation({
    mutationFn: (sprintId: string) => sprintApi.complete(workspaceId, projectId, sprintId),
    onSuccess: async (updated) => {
      await invalidateSprintQueries(
        queryClient,
        getSprintMutationInvalidationKeys(workspaceId, projectId, updated.id),
      )
    },
  })
}

export function useDeleteSprintMutation(workspaceId: string, projectId: string) {
  const queryClient = useQueryClient()

  return useMutation({
    mutationFn: (sprintId: string) => sprintApi.delete(workspaceId, projectId, sprintId),
    onSuccess: async (_data, sprintId) => {
      queryClient.removeQueries({
        queryKey: sprintKeys.detail(workspaceId, projectId, sprintId),
        exact: true,
      })
      await invalidateSprintQueries(
        queryClient,
        getSprintMutationInvalidationKeys(workspaceId, projectId),
      )
    },
  })
}

export function useSprintIssuesQuery(
  workspaceId: string | null | undefined,
  projectId: string | null | undefined,
  sprintId: string | null | undefined,
  params: SprintIssueListParams = {},
) {
  const normalizedParams = buildSprintIssueListQueryParams(params)

  return useQuery<IssuePageResponse>({
    queryKey: sprintKeys.issuesList(
      workspaceId ?? '',
      projectId ?? '',
      sprintId ?? '',
      normalizedParams,
    ),
    queryFn: () => sprintApi.listIssues(workspaceId!, projectId!, sprintId!, params),
    enabled: Boolean(workspaceId) && Boolean(projectId) && Boolean(sprintId),
    retry: shouldRetrySprintRequest,
  })
}

export function useAssignedSprintIssueIdsQuery(
  workspaceId: string | null | undefined,
  projectId: string | null | undefined,
  enabled = true,
) {
  return useQuery<Set<string>>({
    queryKey: sprintKeys.assignedIssueIds(workspaceId ?? '', projectId ?? ''),
    queryFn: () => fetchAllAssignedSprintIssueIds(workspaceId!, projectId!),
    enabled: Boolean(workspaceId) && Boolean(projectId) && enabled,
    retry: shouldRetrySprintRequest,
  })
}

export function useAddIssueToSprintMutation(
  workspaceId: string,
  projectId: string,
  sprintId: string,
) {
  const queryClient = useQueryClient()

  return useMutation({
    mutationFn: (issueId: string) => sprintApi.addIssue(workspaceId, projectId, sprintId, issueId),
    onSuccess: async (_data, issueId) => {
      await invalidateSprintQueries(
        queryClient,
        getSprintIssueMutationInvalidationKeys(workspaceId, projectId, sprintId, issueId),
      )
    },
    onError: async (error, issueId) => {
      if (axios.isAxiosError(error) && error.response?.status === 409) {
        await invalidateSprintQueries(
          queryClient,
          getSprintIssueMutationInvalidationKeys(workspaceId, projectId, sprintId, issueId),
        )
      }
    },
  })
}

export function useRemoveIssueFromSprintMutation(
  workspaceId: string,
  projectId: string,
  sprintId: string,
) {
  const queryClient = useQueryClient()

  return useMutation({
    mutationFn: (issueId: string) =>
      sprintApi.removeIssue(workspaceId, projectId, sprintId, issueId),
    onSuccess: async (_data, issueId) => {
      await invalidateSprintQueries(
        queryClient,
        getSprintIssueMutationInvalidationKeys(workspaceId, projectId, sprintId, issueId),
      )
    },
  })
}
