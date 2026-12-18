import { format } from 'date-fns'
import {
  Activity,
  AlertCircle,
  CheckCircle2,
  ExternalLink,
  GitBranch,
  GitFork,
  Link2,
  RefreshCw,
  RotateCcw,
  Unlink,
} from 'lucide-react'
import { useState } from 'react'
import {
  Badge,
  Button,
  Card,
  CardContent,
  CardDescription,
  CardHeader,
  CardTitle,
  EmptyState,
  LoadingState,
} from '@/components/ui'
import { ConnectGitHubAppDialog } from '@/features/github/components/connect-github-app-dialog'
import { ConnectGitHubDialog } from '@/features/github/components/connect-github-dialog'
import {
  useDisconnectGitHubMutation,
  useGitHubAppStatusQuery,
  useProjectGitHubQuery,
  useProjectWebhookHealthQuery,
  useRetryWebhookDeliveryMutation,
} from '@/features/github/hooks/use-github'
import { ConfirmDialog } from '@/features/workspace/components/confirm-dialog'
import { normalizeApiError } from '@/lib/api-error'
import type { GitHubWebhookFailureSummary } from '@/types/github'

export interface ProjectGitHubSectionProps {
  workspaceId: string
  projectId: string
  canManageProject: boolean
}

function getSafeExternalGitHubUrl(url: string): string | null {
  try {
    const parsed = new URL(url)
    if (parsed.protocol === 'https:' && parsed.hostname === 'github.com') {
      return parsed.toString()
    }
    return null
  } catch {
    return null
  }
}

function formatTimestamp(iso: string | null): string {
  if (!iso) return '—'
  const parsed = new Date(iso)
  if (Number.isNaN(parsed.getTime())) return '—'
  return format(parsed, 'MMM d, yyyy · h:mm a')
}

export function ProjectGitHubSection({
  workspaceId,
  projectId,
  canManageProject,
}: ProjectGitHubSectionProps) {
  const githubQuery = useProjectGitHubQuery(workspaceId, projectId)
  const disconnectMutation = useDisconnectGitHubMutation(workspaceId, projectId)

  const repository = githubQuery.data ?? null
  const appStatusQuery = useGitHubAppStatusQuery(
    workspaceId,
    projectId,
    canManageProject,
  )
  const appStatus = appStatusQuery.data
  const isInstallationSuspended =
    repository?.connectionMode === 'GITHUB_APP'
      ? appStatus?.status === 'SUSPENDED'
      : appStatus?.status === 'SUSPENDED'
  const isRepoUnavailable = Boolean(
    repository && repository.connectionMode === 'GITHUB_APP' && !repository.active,
  )
  const webhookHealthQuery = useProjectWebhookHealthQuery(
    workspaceId,
    projectId,
    canManageProject && Boolean(repository),
  )
  const retryMutation = useRetryWebhookDeliveryMutation(workspaceId, projectId)

  const [isConnectOpen, setIsConnectOpen] = useState(false)
  const [isAppConnectOpen, setIsAppConnectOpen] = useState(false)
  const [isDisconnectOpen, setIsDisconnectOpen] = useState(false)
  const [disconnectError, setDisconnectError] = useState<string | null>(null)
  const [retryTarget, setRetryTarget] = useState<GitHubWebhookFailureSummary | null>(null)
  const [retryError, setRetryError] = useState<string | null>(null)
  const [retrySuccessMessage, setRetrySuccessMessage] = useState<string | null>(null)
  const [prevScopeKey, setPrevScopeKey] = useState(`${workspaceId}:${projectId}`)

  const scopeKey = `${workspaceId}:${projectId}`
  if (prevScopeKey !== scopeKey) {
    setPrevScopeKey(scopeKey)
    setIsConnectOpen(false)
    setIsAppConnectOpen(false)
    setIsDisconnectOpen(false)
    setDisconnectError(null)
    setRetryTarget(null)
    setRetryError(null)
    setRetrySuccessMessage(null)
  }

  const handleDisconnect = async () => {
    if (disconnectMutation.isPending) return
    setDisconnectError(null)
    try {
      await disconnectMutation.mutateAsync()
      setIsDisconnectOpen(false)
    } catch (error) {
      setDisconnectError(normalizeApiError(error).message)
    }
  }

  const handleConfirmRetry = async () => {
    if (!retryTarget || retryMutation.isPending) return
    setRetryError(null)
    try {
      const response = await retryMutation.mutateAsync(retryTarget.id)
      setRetryTarget(null)
      setRetrySuccessMessage(
        `Delivery ${response.githubDeliveryId} queued for background processing.`,
      )
    } catch (error) {
      setRetryError(normalizeApiError(error).message)
    }
  }

  const safeHtmlUrl = repository ? getSafeExternalGitHubUrl(repository.htmlUrl) : null
  const health = webhookHealthQuery.data

  return (
    <>
      <Card>
        <CardHeader className="flex flex-col gap-3 sm:flex-row sm:items-start sm:justify-between">
          <div className="min-w-0 space-y-1">
            <div className="flex flex-wrap items-center gap-2">
              <CardTitle className="text-sm">GitHub Repository</CardTitle>
              {repository && (
                <Badge variant={isRepoUnavailable ? 'danger' : isInstallationSuspended ? 'warning' : 'success'}>
                  {isRepoUnavailable ? 'Unavailable' : isInstallationSuspended ? 'Suspended' : 'Connected'}
                </Badge>
              )}
              {repository && (
                <Badge variant="outline">
                  {repository.connectionMode === 'GITHUB_APP' ? 'GitHub App' : 'Manual'}
                </Badge>
              )}
            </div>
            <CardDescription>
              Link a GitHub repository to associate repository metadata with this project.
            </CardDescription>
          </div>

          {canManageProject && !githubQuery.isLoading && !githubQuery.isError && (
            <div className="flex shrink-0 flex-wrap items-center gap-2">
              {repository ? (
                <Button
                  type="button"
                  variant="secondary"
                  size="sm"
                  disabled={disconnectMutation.isPending}
                  onClick={() => {
                    setDisconnectError(null)
                    setIsDisconnectOpen(true)
                  }}
                >
                  <Unlink className="h-3.5 w-3.5" aria-hidden="true" />
                  Disconnect repository
                </Button>
              ) : appStatus?.appEnabled ? (
                <>
                  <Button
                    type="button"
                    size="sm"
                    disabled={appStatus.status === 'SUSPENDED'}
                    onClick={() => setIsAppConnectOpen(true)}
                  >
                    <Link2 className="h-3.5 w-3.5" aria-hidden="true" />
                    {appStatus.status === 'SUSPENDED'
                      ? 'Installation suspended'
                      : appStatus.installationConnected
                        ? 'Select GitHub repository'
                        : 'Connect via GitHub App'}
                  </Button>
                  {appStatus.manualConnectionEnabled && (
                    <Button
                      type="button"
                      variant="secondary"
                      size="sm"
                      onClick={() => setIsConnectOpen(true)}
                    >
                      Manual setup
                    </Button>
                  )}
                </>
              ) : (
                <Button
                  type="button"
                  variant="secondary"
                  size="sm"
                  onClick={() => setIsConnectOpen(true)}
                >
                  <Link2 className="h-3.5 w-3.5" aria-hidden="true" />
                  Connect repository
                </Button>
              )}
            </div>
          )}
        </CardHeader>

        <CardContent className="space-y-4">
          {githubQuery.isLoading ? (
            <LoadingState label="Loading GitHub repository..." className="py-8" />
          ) : githubQuery.isError ? (
            <div
              role="alert"
              className="flex flex-col items-start justify-between gap-3 rounded-md border border-rose-200 bg-rose-50/70 p-4 sm:flex-row sm:items-center"
            >
              <div className="flex min-w-0 items-start gap-2.5 text-xs text-rose-700">
                <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-rose-600" aria-hidden="true" />
                <div className="min-w-0 space-y-0.5">
                  <p className="font-medium text-rose-900">Unable to load GitHub repository</p>
                  <p className="break-words text-rose-700">
                    {normalizeApiError(githubQuery.error).message}
                  </p>
                </div>
              </div>
              <Button
                type="button"
                variant="secondary"
                size="sm"
                className="shrink-0"
                onClick={() => void githubQuery.refetch()}
                isLoading={githubQuery.isFetching}
                disabled={githubQuery.isFetching}
              >
                <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
                Retry
              </Button>
            </div>
          ) : repository ? (
            <>
              {isRepoUnavailable && (
                <div
                  role="alert"
                  className="flex items-start gap-2.5 rounded-md border border-rose-200 bg-rose-50/70 p-3 text-xs text-rose-800"
                >
                  <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-rose-600" aria-hidden="true" />
                  <p>
                    Repository access was revoked or the GitHub App installation was removed. New
                    webhook events will not be processed, while historical issue references and
                    activity remain preserved.
                  </p>
                </div>
              )}
              {!isRepoUnavailable && isInstallationSuspended && (
                <div
                  role="alert"
                  className="flex items-start gap-2.5 rounded-md border border-amber-200 bg-amber-50/70 p-3 text-xs text-amber-900"
                >
                  <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-amber-600" aria-hidden="true" />
                  <p>
                    The workspace GitHub App installation is currently suspended on GitHub.
                    Incoming webhooks are paused until the installation is unsuspended.
                  </p>
                </div>
              )}
              <div className="flex flex-col gap-3 rounded-md border border-slate-200/80 bg-slate-50/60 p-4">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <div className="flex min-w-0 items-center gap-2">
                    <GitFork className="h-4 w-4 shrink-0 text-slate-500" aria-hidden="true" />
                    <span className="min-w-0 break-all text-sm font-semibold text-slate-900">
                      {repository.fullName}
                    </span>
                  </div>

                  {repository.defaultBranch && (
                    <Badge variant="outline" className="font-mono">
                      <GitBranch className="h-3 w-3" aria-hidden="true" />
                      {repository.defaultBranch}
                    </Badge>
                  )}
                </div>

                <div className="flex flex-wrap items-center gap-x-4 gap-y-1 text-xs text-slate-600">
                  {safeHtmlUrl ? (
                    <a
                      href={safeHtmlUrl}
                      target="_blank"
                      rel="noopener noreferrer"
                      className="inline-flex min-w-0 max-w-full items-center gap-1.5 break-all font-medium text-indigo-600 transition-colors hover:text-indigo-700 hover:underline"
                    >
                      <span className="break-all">{repository.htmlUrl}</span>
                      <ExternalLink className="h-3.5 w-3.5 shrink-0" aria-hidden="true" />
                    </a>
                  ) : (
                    <span className="break-all text-slate-600">{repository.htmlUrl}</span>
                  )}
                </div>
              </div>

              {canManageProject ? (
                <div className="space-y-3 rounded-md border border-slate-200/80 bg-white p-4">
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <div className="flex items-center gap-2">
                      <Activity className="h-4 w-4 text-slate-500" aria-hidden="true" />
                      <h4 className="text-xs font-semibold uppercase tracking-wide text-slate-700">
                        Webhook Delivery Health
                      </h4>
                    </div>
                    <Button
                      type="button"
                      variant="ghost"
                      size="sm"
                      onClick={() => void webhookHealthQuery.refetch()}
                      isLoading={webhookHealthQuery.isFetching}
                      disabled={webhookHealthQuery.isFetching}
                    >
                      <RefreshCw className="h-3 w-3" aria-hidden="true" />
                      Refresh
                    </Button>
                  </div>

                  {retrySuccessMessage && (
                    <div
                      role="status"
                      className="flex items-center gap-2 rounded-md border border-emerald-200 bg-emerald-50 px-3 py-2 text-xs text-emerald-800"
                    >
                      <CheckCircle2 className="h-3.5 w-3.5 shrink-0 text-emerald-600" aria-hidden="true" />
                      <span className="break-all">{retrySuccessMessage}</span>
                    </div>
                  )}

                  {webhookHealthQuery.isLoading ? (
                    <LoadingState label="Loading webhook health..." className="py-4" />
                  ) : webhookHealthQuery.isError ? (
                    <div
                      role="alert"
                      className="flex flex-col items-start justify-between gap-2 rounded-md border border-rose-200 bg-rose-50/70 p-3 text-xs text-rose-700 sm:flex-row sm:items-center"
                    >
                      <div className="flex min-w-0 items-start gap-2">
                        <AlertCircle className="mt-0.5 h-3.5 w-3.5 shrink-0" aria-hidden="true" />
                        <span className="break-words">
                          {normalizeApiError(webhookHealthQuery.error).message}
                        </span>
                      </div>
                      <Button
                        type="button"
                        variant="secondary"
                        size="sm"
                        onClick={() => void webhookHealthQuery.refetch()}
                      >
                        Retry
                      </Button>
                    </div>
                  ) : health ? (
                    <div className="space-y-3 text-xs">
                      <div className="grid grid-cols-2 gap-2 sm:grid-cols-5">
                        <div className="rounded border border-slate-100 bg-slate-50/70 px-2.5 py-2">
                          <p className="text-[11px] text-slate-500">Total</p>
                          <p className="font-semibold text-slate-900">{health.totalDeliveries}</p>
                        </div>
                        <div className="rounded border border-slate-100 bg-slate-50/70 px-2.5 py-2">
                          <p className="text-[11px] text-slate-500">Processed</p>
                          <p className="font-semibold text-emerald-700">
                            {health.countsByStatus?.PROCESSED ?? 0}
                          </p>
                        </div>
                        <div className="rounded border border-slate-100 bg-slate-50/70 px-2.5 py-2">
                          <p className="text-[11px] text-slate-500">Queued</p>
                          <p className="font-semibold text-slate-700">
                            {health.countsByStatus?.RECEIVED ?? 0}
                          </p>
                        </div>
                        <div className="rounded border border-slate-100 bg-slate-50/70 px-2.5 py-2">
                          <p className="text-[11px] text-slate-500">Processing</p>
                          <p className="font-semibold text-indigo-700">
                            {health.countsByStatus?.PROCESSING ?? 0}
                          </p>
                        </div>
                        <div className="rounded border border-slate-100 bg-slate-50/70 px-2.5 py-2">
                          <p className="text-[11px] text-slate-500">Failed</p>
                          <p className="font-semibold text-rose-700">
                            {health.countsByStatus?.FAILED ?? 0}
                          </p>
                        </div>
                      </div>

                      <div className="flex flex-wrap gap-x-6 gap-y-1 text-[11px] text-slate-500">
                        <span>Last received: {formatTimestamp(health.lastReceivedAt)}</span>
                        <span>Last processed: {formatTimestamp(health.lastProcessedAt)}</span>
                      </div>

                      {(health.recentFailures ?? []).length > 0 ? (
                        <div className="space-y-2 border-t border-slate-100 pt-3">
                          <p className="font-medium text-slate-700">Recent Failed Deliveries</p>
                          <ul className="space-y-2">
                            {(health.recentFailures ?? []).map((failure) => (
                              <li
                                key={failure.id}
                                className="flex flex-col gap-2 rounded-md border border-rose-200/70 bg-rose-50/40 p-3 sm:flex-row sm:items-center sm:justify-between"
                              >
                                <div className="min-w-0 space-y-1">
                                  <div className="flex flex-wrap items-center gap-1.5">
                                    <Badge variant="danger">{failure.eventType}</Badge>
                                    <span className="font-mono text-[11px] break-all text-slate-600">
                                      {failure.githubDeliveryId}
                                    </span>
                                    <span className="text-[11px] text-slate-500">
                                      ({failure.attempts} attempts)
                                    </span>
                                  </div>
                                  {failure.lastError && (
                                    <p className="break-words text-rose-800">{failure.lastError}</p>
                                  )}
                                  <p className="text-[11px] text-slate-500">
                                    Failed: {formatTimestamp(failure.lastFailedAt ?? failure.receivedAt)}
                                  </p>
                                </div>

                                <Button
                                  type="button"
                                  variant="secondary"
                                  size="sm"
                                  className="shrink-0"
                                  disabled={retryMutation.isPending}
                                  onClick={() => {
                                    setRetryError(null)
                                    setRetrySuccessMessage(null)
                                    setRetryTarget(failure)
                                  }}
                                >
                                  <RotateCcw className="h-3.5 w-3.5" aria-hidden="true" />
                                  Retry delivery
                                </Button>
                              </li>
                            ))}
                          </ul>
                        </div>
                      ) : (
                        <p className="text-[11px] text-slate-500">
                          No failed webhook deliveries recorded.
                        </p>
                      )}
                    </div>
                  ) : null}
                </div>
              ) : (
                <p className="text-xs text-slate-500">
                  Webhook delivery diagnostics are available to workspace administrators and
                  maintainers.
                </p>
              )}
            </>
          ) : (
            <EmptyState
              icon={GitFork}
              title="No GitHub repository connected"
              description={
                canManageProject
                  ? 'Connect a GitHub repository manually to associate it with this project.'
                  : 'No GitHub repository has been connected to this project yet.'
              }
              className="py-8"
              action={
                canManageProject ? (
                  appStatus?.appEnabled ? (
                    <div className="flex flex-wrap items-center justify-center gap-2">
                      <Button
                        type="button"
                        size="sm"
                        disabled={appStatus.status === 'SUSPENDED'}
                        onClick={() => setIsAppConnectOpen(true)}
                      >
                        <Link2 className="h-3.5 w-3.5" aria-hidden="true" />
                        {appStatus.status === 'SUSPENDED'
                          ? 'Installation suspended'
                          : appStatus.installationConnected
                            ? 'Select GitHub repository'
                            : 'Connect via GitHub App'}
                      </Button>
                      {appStatus.manualConnectionEnabled && (
                        <Button
                          type="button"
                          variant="secondary"
                          size="sm"
                          onClick={() => setIsConnectOpen(true)}
                        >
                          Manual setup
                        </Button>
                      )}
                    </div>
                  ) : (
                    <Button
                      type="button"
                      variant="secondary"
                      size="sm"
                      onClick={() => setIsConnectOpen(true)}
                    >
                      <Link2 className="h-3.5 w-3.5" aria-hidden="true" />
                      Connect repository
                    </Button>
                  )
                ) : undefined
              }
            />
          )}
        </CardContent>
      </Card>

      {canManageProject && (
        <>
          <ConnectGitHubDialog
            workspaceId={workspaceId}
            projectId={projectId}
            open={isConnectOpen}
            onOpenChange={setIsConnectOpen}
          />
          <ConnectGitHubAppDialog
            workspaceId={workspaceId}
            projectId={projectId}
            open={isAppConnectOpen}
            onOpenChange={setIsAppConnectOpen}
            appStatus={appStatus}
          />
        </>
      )}

      {canManageProject && repository && (
        <ConfirmDialog
          open={isDisconnectOpen}
          onOpenChange={(open) => {
            if (!open && !disconnectMutation.isPending) {
              setIsDisconnectOpen(false)
              setDisconnectError(null)
            }
          }}
          title="Disconnect GitHub repository"
          description={`Disconnect "${repository.fullName}" from this project? This removes the project's repository connection. Historical GitHub issue activity and reference records are retained by the backend.`}
          confirmLabel={disconnectMutation.isPending ? 'Disconnecting...' : 'Disconnect repository'}
          confirmVariant="danger"
          isPending={disconnectMutation.isPending}
          errorMessage={disconnectError}
          onConfirm={handleDisconnect}
        />
      )}

      {canManageProject && retryTarget && (
        <ConfirmDialog
          open={Boolean(retryTarget)}
          onOpenChange={(open) => {
            if (!open && !retryMutation.isPending) {
              setRetryTarget(null)
              setRetryError(null)
            }
          }}
          title="Retry failed webhook delivery"
          description={`Queue failed ${retryTarget.eventType} delivery (${retryTarget.githubDeliveryId}) for background processing? Retrying queues the delivery for one controlled attempt and does not guarantee success.`}
          confirmLabel={retryMutation.isPending ? 'Queueing retry...' : 'Queue retry'}
          confirmVariant="primary"
          isPending={retryMutation.isPending}
          errorMessage={retryError}
          onConfirm={handleConfirmRetry}
        />
      )}
    </>
  )
}
