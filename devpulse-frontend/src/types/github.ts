export type GitHubConnectionMode = 'MANUAL' | 'GITHUB_APP'

export type GitHubInstallationStatus = 'ACTIVE' | 'SUSPENDED' | 'DELETED'

export interface ConnectGitHubRepositoryRequest {
  githubRepositoryId: number
  ownerLogin: string
  repositoryName: string
  htmlUrl: string
  defaultBranch?: string | null
  installationId?: number | null
}

export interface GitHubRepositoryResponse {
  id: string
  workspaceId: string
  projectId: string
  githubRepositoryId: number
  ownerLogin: string
  repositoryName: string
  fullName: string
  htmlUrl: string
  defaultBranch: string | null
  installationId: number | null
  connectionMode?: GitHubConnectionMode
  active: boolean
  createdAt: string
  updatedAt: string
}

export interface GitHubAppInstallationStatusResponse {
  appEnabled: boolean
  manualConnectionEnabled: boolean
  installationConnected: boolean
  githubInstallationId: number | null
  accountLogin: string | null
  accountType: string | null
  status: GitHubInstallationStatus | null
}

export interface GitHubAppInstallUrlResponse {
  installUrl: string
  expiresAt: string
}

export interface GitHubAppCallbackRequest {
  state: string
  installationId?: number | null
  setupAction: string
}

export interface GitHubAppCallbackResponse {
  installationRecordId: string | null
  githubInstallationId: number | null
  accountLogin: string | null
  accountType: string | null
  status: GitHubInstallationStatus | null
  setupAction: string
  workspaceId: string
  projectId: string
}

export interface GitHubAppRepositoryItemResponse {
  githubRepositoryId: number
  ownerLogin: string
  repositoryName: string
  fullName: string
  htmlUrl: string
  defaultBranch: string | null
  privateRepo: boolean
}

export interface GitHubAppRepositoryListResponse {
  totalCount: number
  page: number
  perPage: number
  hasNext: boolean
  items: GitHubAppRepositoryItemResponse[]
}

export interface ConnectGitHubAppRepositoryRequest {
  githubRepositoryId: number
}

export type GitHubReferenceType = 'COMMIT' | 'PULL_REQUEST'

export interface GitHubIssueReferenceResponse {
  id: string
  referenceType: GitHubReferenceType
  externalId: string
  title: string | null
  url: string
  authorLogin: string | null
  state: string | null
  headSha: string | null
  createdAt: string
  updatedAt: string
}

export interface GitHubIssueReferenceListResponse {
  items: GitHubIssueReferenceResponse[]
}

export type WebhookDeliveryStatus = 'RECEIVED' | 'PROCESSING' | 'PROCESSED' | 'FAILED'

export interface GitHubWebhookFailureSummary {
  id: string
  githubDeliveryId: string
  eventType: string
  attempts: number
  lastFailedAt: string | null
  lastError: string | null
  receivedAt: string
}

export interface GitHubWebhookHealthResponse {
  connected: boolean
  totalDeliveries: number
  countsByStatus: Record<WebhookDeliveryStatus, number>
  lastReceivedAt: string | null
  lastProcessedAt: string | null
  recentFailures: GitHubWebhookFailureSummary[]
}

export interface GitHubWebhookRetryResponse {
  deliveryId: string
  githubDeliveryId: string
  status: WebhookDeliveryStatus
  previousAttempts: number
  retryAuditId: string
  requestedAt: string
}
