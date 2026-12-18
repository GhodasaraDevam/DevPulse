import { apiClient } from '../../../api/client.ts'
import type {
  ConnectGitHubAppRepositoryRequest,
  ConnectGitHubRepositoryRequest,
  GitHubAppCallbackRequest,
  GitHubAppCallbackResponse,
  GitHubAppInstallationStatusResponse,
  GitHubAppInstallUrlResponse,
  GitHubAppRepositoryListResponse,
  GitHubIssueReferenceListResponse,
  GitHubRepositoryResponse,
  GitHubWebhookHealthResponse,
  GitHubWebhookRetryResponse,
} from '../../../types/github.ts'

function buildProjectGitHubPath(workspaceId: string, projectId: string): string {
  return `/api/v1/workspaces/${encodeURIComponent(workspaceId)}/projects/${encodeURIComponent(projectId)}/github`
}

function buildIssueGitHubReferencesPath(
  workspaceId: string,
  projectId: string,
  issueId: string,
): string {
  return `/api/v1/workspaces/${encodeURIComponent(workspaceId)}/projects/${encodeURIComponent(projectId)}/issues/${encodeURIComponent(issueId)}/github-references`
}

export const githubApi = {
  async getRepository(
    workspaceId: string,
    projectId: string,
  ): Promise<GitHubRepositoryResponse> {
    const response = await apiClient.get<GitHubRepositoryResponse>(
      buildProjectGitHubPath(workspaceId, projectId),
    )
    return response.data
  },

  async connectRepository(
    workspaceId: string,
    projectId: string,
    payload: ConnectGitHubRepositoryRequest,
  ): Promise<GitHubRepositoryResponse> {
    const response = await apiClient.post<GitHubRepositoryResponse>(
      buildProjectGitHubPath(workspaceId, projectId),
      payload,
    )
    return response.data
  },

  async disconnectRepository(workspaceId: string, projectId: string): Promise<void> {
    await apiClient.delete(buildProjectGitHubPath(workspaceId, projectId))
  },

  async listIssueReferences(
    workspaceId: string,
    projectId: string,
    issueId: string,
  ): Promise<GitHubIssueReferenceListResponse> {
    const response = await apiClient.get<GitHubIssueReferenceListResponse>(
      buildIssueGitHubReferencesPath(workspaceId, projectId, issueId),
    )
    return response.data
  },

  async getWebhookHealth(
    workspaceId: string,
    projectId: string,
  ): Promise<GitHubWebhookHealthResponse> {
    const response = await apiClient.get<GitHubWebhookHealthResponse>(
      `${buildProjectGitHubPath(workspaceId, projectId)}/webhook-health`,
    )
    return response.data
  },

  async retryWebhookDelivery(
    workspaceId: string,
    projectId: string,
    deliveryId: string,
  ): Promise<GitHubWebhookRetryResponse> {
    const response = await apiClient.post<GitHubWebhookRetryResponse>(
      `${buildProjectGitHubPath(workspaceId, projectId)}/deliveries/${encodeURIComponent(deliveryId)}/retry`,
    )
    return response.data
  },

  async getAppStatus(
    workspaceId: string,
    projectId: string,
  ): Promise<GitHubAppInstallationStatusResponse> {
    const response = await apiClient.get<GitHubAppInstallationStatusResponse>(
      `${buildProjectGitHubPath(workspaceId, projectId)}/app/status`,
    )
    return response.data
  },

  async getAppInstallUrl(
    workspaceId: string,
    projectId: string,
  ): Promise<GitHubAppInstallUrlResponse> {
    const response = await apiClient.post<GitHubAppInstallUrlResponse>(
      `${buildProjectGitHubPath(workspaceId, projectId)}/app/install-url`,
    )
    return response.data
  },

  async submitAppCallback(
    payload: GitHubAppCallbackRequest,
  ): Promise<GitHubAppCallbackResponse> {
    const response = await apiClient.post<GitHubAppCallbackResponse>(
      '/api/v1/github/app/callback',
      payload,
    )
    return response.data
  },

  async listAppRepositories(
    workspaceId: string,
    projectId: string,
    page = 1,
    perPage = 10,
  ): Promise<GitHubAppRepositoryListResponse> {
    const response = await apiClient.get<GitHubAppRepositoryListResponse>(
      `${buildProjectGitHubPath(workspaceId, projectId)}/app/repositories`,
      { params: { page, per_page: perPage } },
    )
    return response.data
  },

  async connectAppRepository(
    workspaceId: string,
    projectId: string,
    payload: ConnectGitHubAppRepositoryRequest,
  ): Promise<GitHubRepositoryResponse> {
    const response = await apiClient.post<GitHubRepositoryResponse>(
      `${buildProjectGitHubPath(workspaceId, projectId)}/app/connect`,
      payload,
    )
    return response.data
  },
}
