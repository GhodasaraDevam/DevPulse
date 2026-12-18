import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import axios from 'axios'
import { githubApi } from '../api/github-api.ts'
import { githubKeys } from '../lib/github-query-keys.ts'
import type {
  ConnectGitHubAppRepositoryRequest,
  ConnectGitHubRepositoryRequest,
  GitHubAppCallbackRequest,
  GitHubAppInstallationStatusResponse,
  GitHubAppRepositoryListResponse,
  GitHubIssueReferenceListResponse,
  GitHubRepositoryResponse,
  GitHubWebhookHealthResponse,
} from '../../../types/github.ts'

export { githubKeys }

const NON_RETRYABLE_STATUSES = new Set([400, 401, 403, 404, 409])

export function shouldRetryGitHubRequest(failureCount: number, error: unknown): boolean {
  if (axios.isAxiosError(error)) {
    const status = error.response?.status
    if (status !== undefined && NON_RETRYABLE_STATUSES.has(status)) {
      return false
    }
  }
  return failureCount < 1
}

/**
 * Fetches the connected GitHub repository for a project, mapping HTTP 404 to `null`
 * ("not connected") while preserving all other HTTP/network errors (401, 403, 409, 5xx).
 */
export async function fetchProjectGitHubOrNull(
  workspaceId: string,
  projectId: string,
): Promise<GitHubRepositoryResponse | null> {
  try {
    return await githubApi.getRepository(workspaceId, projectId)
  } catch (error) {
    if (axios.isAxiosError(error) && error.response?.status === 404) {
      return null
    }
    throw error
  }
}

export function useProjectGitHubQuery(
  workspaceId: string | null | undefined,
  projectId: string | null | undefined,
) {
  return useQuery<GitHubRepositoryResponse | null>({
    queryKey: githubKeys.project(workspaceId ?? '', projectId ?? ''),
    queryFn: () => fetchProjectGitHubOrNull(workspaceId!, projectId!),
    enabled: Boolean(workspaceId) && Boolean(projectId),
    retry: shouldRetryGitHubRequest,
  })
}

export function useConnectGitHubMutation(workspaceId: string, projectId: string) {
  const queryClient = useQueryClient()

  return useMutation({
    mutationFn: (payload: ConnectGitHubRepositoryRequest) =>
      githubApi.connectRepository(workspaceId, projectId, payload),
    onSuccess: async (connected) => {
      queryClient.setQueryData(githubKeys.project(workspaceId, projectId), connected)
      await queryClient.invalidateQueries({
        queryKey: githubKeys.project(workspaceId, projectId),
      })
    },
  })
}

export function useDisconnectGitHubMutation(workspaceId: string, projectId: string) {
  const queryClient = useQueryClient()

  return useMutation({
    mutationFn: () => githubApi.disconnectRepository(workspaceId, projectId),
    onSuccess: async () => {
      queryClient.setQueryData(githubKeys.project(workspaceId, projectId), null)
      await queryClient.invalidateQueries({
        queryKey: githubKeys.project(workspaceId, projectId),
      })
    },
  })
}

export function useIssueGitHubReferencesQuery(
  workspaceId: string | null | undefined,
  projectId: string | null | undefined,
  issueId: string | null | undefined,
  enabled = true,
) {
  return useQuery<GitHubIssueReferenceListResponse>({
    queryKey: githubKeys.issueReferences(workspaceId ?? '', projectId ?? '', issueId ?? ''),
    queryFn: () => githubApi.listIssueReferences(workspaceId!, projectId!, issueId!),
    enabled: enabled && Boolean(workspaceId) && Boolean(projectId) && Boolean(issueId),
    retry: shouldRetryGitHubRequest,
  })
}

export function useProjectWebhookHealthQuery(
  workspaceId: string | null | undefined,
  projectId: string | null | undefined,
  enabled = true,
) {
  return useQuery<GitHubWebhookHealthResponse>({
    queryKey: githubKeys.webhookHealth(workspaceId ?? '', projectId ?? ''),
    queryFn: () => githubApi.getWebhookHealth(workspaceId!, projectId!),
    enabled: enabled && Boolean(workspaceId) && Boolean(projectId),
    retry: shouldRetryGitHubRequest,
  })
}

export function useRetryWebhookDeliveryMutation(workspaceId: string, projectId: string) {
  const queryClient = useQueryClient()

  return useMutation({
    mutationFn: (deliveryId: string) =>
      githubApi.retryWebhookDelivery(workspaceId, projectId, deliveryId),
    onSuccess: async () => {
      await queryClient.invalidateQueries({
        queryKey: githubKeys.webhookHealth(workspaceId, projectId),
      })
    },
  })
}

export function useGitHubAppStatusQuery(
  workspaceId: string | null | undefined,
  projectId: string | null | undefined,
  enabled = true,
) {
  return useQuery<GitHubAppInstallationStatusResponse>({
    queryKey: githubKeys.appStatus(workspaceId ?? '', projectId ?? ''),
    queryFn: () => githubApi.getAppStatus(workspaceId!, projectId!),
    enabled: enabled && Boolean(workspaceId) && Boolean(projectId),
    retry: shouldRetryGitHubRequest,
  })
}

export function useInitiateGitHubAppInstallMutation(workspaceId: string, projectId: string) {
  return useMutation({
    mutationFn: () => githubApi.getAppInstallUrl(workspaceId, projectId),
  })
}

export function useSubmitGitHubAppCallbackMutation() {
  const queryClient = useQueryClient()

  return useMutation({
    mutationFn: (payload: GitHubAppCallbackRequest) => githubApi.submitAppCallback(payload),
    onSuccess: async (result) => {
      await queryClient.invalidateQueries({
        queryKey: githubKeys.appStatus(result.workspaceId, result.projectId),
      })
    },
  })
}

export function useGitHubAppRepositoriesQuery(
  workspaceId: string | null | undefined,
  projectId: string | null | undefined,
  page: number,
  perPage: number,
  enabled = true,
) {
  return useQuery<GitHubAppRepositoryListResponse>({
    queryKey: githubKeys.appRepositories(workspaceId ?? '', projectId ?? '', page, perPage),
    queryFn: () => githubApi.listAppRepositories(workspaceId!, projectId!, page, perPage),
    enabled: enabled && Boolean(workspaceId) && Boolean(projectId),
    retry: shouldRetryGitHubRequest,
  })
}

export function useConnectGitHubAppRepositoryMutation(workspaceId: string, projectId: string) {
  const queryClient = useQueryClient()

  return useMutation({
    mutationFn: (payload: ConnectGitHubAppRepositoryRequest) =>
      githubApi.connectAppRepository(workspaceId, projectId, payload),
    onSuccess: async (connected) => {
      queryClient.setQueryData(githubKeys.project(workspaceId, projectId), connected)
      await queryClient.invalidateQueries({
        queryKey: githubKeys.project(workspaceId, projectId),
      })
    },
  })
}
