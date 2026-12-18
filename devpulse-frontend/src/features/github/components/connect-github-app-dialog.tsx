import { AlertCircle, Check, ExternalLink, Lock, RefreshCw } from 'lucide-react'
import { useState } from 'react'
import {
  Badge,
  Button,
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
  LoadingState,
} from '@/components/ui'
import {
  useConnectGitHubAppRepositoryMutation,
  useGitHubAppRepositoriesQuery,
  useInitiateGitHubAppInstallMutation,
} from '@/features/github/hooks/use-github'
import { normalizeApiError } from '@/lib/api-error'
import type { GitHubAppInstallationStatusResponse } from '@/types/github'

export interface ConnectGitHubAppDialogProps {
  workspaceId: string
  projectId: string
  open: boolean
  onOpenChange: (open: boolean) => void
  appStatus: GitHubAppInstallationStatusResponse | null | undefined
  onRedirect?: (url: string) => void
}

const PAGE_SIZE = 10

export function ConnectGitHubAppDialog({
  workspaceId,
  projectId,
  open,
  onOpenChange,
  appStatus,
  onRedirect,
}: ConnectGitHubAppDialogProps) {
  const [page, setPage] = useState(1)
  const [selectedRepoId, setSelectedRepoId] = useState<number | null>(null)
  const [actionError, setActionError] = useState<string | null>(null)
  const [prevOpen, setPrevOpen] = useState(open)

  if (prevOpen !== open) {
    setPrevOpen(open)
    if (open) {
      setPage(1)
      setSelectedRepoId(null)
      setActionError(null)
    }
  }

  const installationConnected = Boolean(appStatus?.installationConnected)
  const repositoriesQuery = useGitHubAppRepositoriesQuery(
    workspaceId,
    projectId,
    page,
    PAGE_SIZE,
    open && installationConnected,
  )
  const installMutation = useInitiateGitHubAppInstallMutation(workspaceId, projectId)
  const connectMutation = useConnectGitHubAppRepositoryMutation(workspaceId, projectId)

  const isBusy = installMutation.isPending || connectMutation.isPending

  const handleClose = () => {
    if (isBusy) return
    onOpenChange(false)
  }

  const handleInstallRedirect = async () => {
    if (isBusy) return
    setActionError(null)
    try {
      const response = await installMutation.mutateAsync()
      if (onRedirect) {
        onRedirect(response.installUrl)
      } else {
        window.location.assign(response.installUrl)
      }
    } catch (error) {
      setActionError(normalizeApiError(error).message)
    }
  }

  const handleConnectSelected = async () => {
    if (selectedRepoId === null || isBusy) return
    setActionError(null)
    try {
      await connectMutation.mutateAsync({ githubRepositoryId: selectedRepoId })
      onOpenChange(false)
    } catch (error) {
      setActionError(normalizeApiError(error).message)
    }
  }

  const items = repositoriesQuery.data?.items ?? []

  return (
    <Dialog open={open} onOpenChange={handleClose}>
      <DialogHeader onClose={handleClose}>
        <DialogTitle>Connect via GitHub App</DialogTitle>
        <DialogDescription>
          {installationConnected
            ? `Select a repository from ${appStatus?.accountLogin ?? 'your GitHub installation'} to link with this project.`
            : 'Authorize the DevPulse GitHub App for this workspace, then choose a repository.'}
        </DialogDescription>
      </DialogHeader>

      <DialogContent className="max-h-[calc(100vh-12rem)] space-y-4 overflow-y-auto">
        {actionError && (
          <div
            role="alert"
            className="flex items-start gap-2 rounded-md border border-rose-200 bg-rose-50 px-3 py-2 text-xs text-rose-700"
          >
            <AlertCircle className="mt-0.5 h-3.5 w-3.5 shrink-0" aria-hidden="true" />
            <span>{actionError}</span>
          </div>
        )}

        {!installationConnected ? (
          <div className="space-y-3 rounded-md border border-slate-200 bg-slate-50/70 p-4 text-xs text-slate-700">
            <p>
              No active GitHub App installation is linked to this workspace yet. Installing the app
              on GitHub lets you select repositories without entering repository IDs manually.
            </p>
            <Button
              type="button"
              size="sm"
              onClick={handleInstallRedirect}
              isLoading={installMutation.isPending}
              disabled={isBusy}
            >
              <ExternalLink className="h-3.5 w-3.5" aria-hidden="true" />
              Install GitHub App
            </Button>
          </div>
        ) : repositoriesQuery.isLoading ? (
          <LoadingState label="Loading accessible repositories..." className="py-6" />
        ) : repositoriesQuery.isError ? (
          <div
            role="alert"
            className="flex flex-col items-start justify-between gap-2 rounded-md border border-rose-200 bg-rose-50/70 p-3 text-xs text-rose-700 sm:flex-row sm:items-center"
          >
            <span>{normalizeApiError(repositoriesQuery.error).message}</span>
            <Button
              type="button"
              variant="secondary"
              size="sm"
              onClick={() => void repositoriesQuery.refetch()}
            >
              <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
              Retry
            </Button>
          </div>
        ) : items.length === 0 ? (
          <div className="space-y-3 rounded-md border border-slate-200 bg-slate-50/70 p-4 text-xs text-slate-600">
            <p>No repositories are currently accessible to this GitHub App installation.</p>
            <Button
              type="button"
              variant="secondary"
              size="sm"
              onClick={handleInstallRedirect}
              isLoading={installMutation.isPending}
              disabled={isBusy}
            >
              <ExternalLink className="h-3.5 w-3.5" aria-hidden="true" />
              Manage GitHub App permissions
            </Button>
          </div>
        ) : (
          <div className="space-y-3">
            <ul className="space-y-2" role="radiogroup" aria-label="Accessible GitHub repositories">
              {items.map((repo) => {
                const isSelected = selectedRepoId === repo.githubRepositoryId
                return (
                  <li key={repo.githubRepositoryId}>
                    <button
                      type="button"
                      role="radio"
                      aria-checked={isSelected}
                      onClick={() => setSelectedRepoId(repo.githubRepositoryId)}
                      disabled={isBusy}
                      className={`flex w-full items-center justify-between gap-3 rounded-md border px-3 py-2.5 text-left text-xs transition-colors ${
                        isSelected
                          ? 'border-indigo-500 bg-indigo-50/70 text-slate-900'
                          : 'border-slate-200 bg-white text-slate-700 hover:bg-slate-50'
                      }`}
                    >
                      <div className="min-w-0 space-y-0.5">
                        <div className="flex flex-wrap items-center gap-1.5">
                          <span className="truncate font-semibold">{repo.fullName}</span>
                          {repo.privateRepo && (
                            <Badge variant="outline" className="gap-1">
                              <Lock className="h-2.5 w-2.5" aria-hidden="true" />
                              Private
                            </Badge>
                          )}
                          {repo.defaultBranch && (
                            <Badge variant="outline" className="font-mono">
                              {repo.defaultBranch}
                            </Badge>
                          )}
                        </div>
                        <p className="truncate text-[11px] text-slate-500">{repo.htmlUrl}</p>
                      </div>
                      {isSelected && (
                        <Check className="h-4 w-4 shrink-0 text-indigo-600" aria-hidden="true" />
                      )}
                    </button>
                  </li>
                )
              })}
            </ul>

            <div className="flex items-center justify-between border-t border-slate-100 pt-2 text-xs text-slate-500">
              <span>
                Page {repositoriesQuery.data?.page ?? page} · {repositoriesQuery.data?.totalCount ?? 0} total
              </span>
              <div className="flex items-center gap-2">
                <Button
                  type="button"
                  variant="secondary"
                  size="sm"
                  disabled={page <= 1 || repositoriesQuery.isFetching || isBusy}
                  onClick={() => setPage((p) => Math.max(1, p - 1))}
                >
                  Previous
                </Button>
                <Button
                  type="button"
                  variant="secondary"
                  size="sm"
                  disabled={!repositoriesQuery.data?.hasNext || repositoriesQuery.isFetching || isBusy}
                  onClick={() => setPage((p) => p + 1)}
                >
                  Next
                </Button>
              </div>
            </div>
          </div>
        )}
      </DialogContent>

      <DialogFooter className="justify-between">
        {installationConnected ? (
          <Button
            type="button"
            variant="ghost"
            size="sm"
            onClick={handleInstallRedirect}
            disabled={isBusy}
          >
            <ExternalLink className="h-3.5 w-3.5" aria-hidden="true" />
            Manage GitHub App
          </Button>
        ) : (
          <span />
        )}
        <div className="flex items-center gap-2">
          <Button type="button" variant="secondary" onClick={handleClose} disabled={isBusy}>
            Cancel
          </Button>
          {installationConnected && (
            <Button
              type="button"
              onClick={handleConnectSelected}
              isLoading={connectMutation.isPending}
              disabled={selectedRepoId === null || isBusy}
            >
              {connectMutation.isPending ? 'Connecting...' : 'Connect repository'}
            </Button>
          )}
        </div>
      </DialogFooter>
    </Dialog>
  )
}
