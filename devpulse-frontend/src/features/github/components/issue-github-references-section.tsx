import {
  AlertCircle,
  ExternalLink,
  GitCommitHorizontal,
  GitMerge,
  GitPullRequest,
  RefreshCw,
} from 'lucide-react'
import { Badge, Button, LoadingState } from '@/components/ui'
import { useIssueGitHubReferencesQuery } from '@/features/github/hooks/use-github'
import { normalizeApiError } from '@/lib/api-error'
import type { GitHubIssueReferenceResponse } from '@/types/github'

export interface IssueGitHubReferencesSectionProps {
  workspaceId: string
  projectId: string
  issueId: string
}

function getSafeExternalGitHubUrl(url: string): string | null {
  try {
    const parsed = new URL(url)
    if (parsed.protocol === 'https:' && parsed.hostname.toLowerCase() === 'github.com') {
      return parsed.toString()
    }
    return null
  } catch {
    return null
  }
}

function getPullRequestStateBadgeVariant(state: string): 'success' | 'brand' | 'default' {
  const normalized = state.trim().toLowerCase()
  if (normalized === 'merged') return 'success'
  if (normalized === 'open') return 'brand'
  return 'default'
}

function formatReferenceIdentifier(ref: GitHubIssueReferenceResponse): string {
  if (ref.referenceType === 'PULL_REQUEST') {
    return `#${ref.externalId}`
  }
  return ref.externalId.length > 7 ? ref.externalId.slice(0, 7) : ref.externalId
}

export function IssueGitHubReferencesSection({
  workspaceId,
  projectId,
  issueId,
}: IssueGitHubReferencesSectionProps) {
  const referencesQuery = useIssueGitHubReferencesQuery(workspaceId, projectId, issueId)
  const items = referencesQuery.data?.items ?? []

  return (
    <section
      aria-labelledby="issue-github-references-heading"
      className="space-y-3 border-t border-slate-100 pt-4"
    >
      <div className="flex items-center justify-between gap-2">
        <h3
          id="issue-github-references-heading"
          className="flex items-center gap-1.5 text-xs font-medium uppercase tracking-wide text-slate-400"
        >
          <GitPullRequest className="h-3.5 w-3.5" aria-hidden="true" />
          GitHub References
          {!referencesQuery.isLoading && !referencesQuery.isError && (
            <span className="font-normal text-slate-400">({items.length})</span>
          )}
        </h3>
      </div>

      {referencesQuery.isLoading ? (
        <LoadingState label="Loading GitHub references..." className="py-4" />
      ) : referencesQuery.isError ? (
        <div
          role="alert"
          className="flex flex-col items-start justify-between gap-2 rounded-md border border-rose-200 bg-rose-50/70 p-3 text-xs text-rose-700 sm:flex-row sm:items-center"
        >
          <div className="flex min-w-0 items-start gap-2">
            <AlertCircle className="mt-0.5 h-3.5 w-3.5 shrink-0 text-rose-600" aria-hidden="true" />
            <span className="break-words">{normalizeApiError(referencesQuery.error).message}</span>
          </div>
          <Button
            type="button"
            variant="secondary"
            size="sm"
            className="shrink-0"
            onClick={() => void referencesQuery.refetch()}
            isLoading={referencesQuery.isFetching}
            disabled={referencesQuery.isFetching}
          >
            <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
            Retry
          </Button>
        </div>
      ) : items.length === 0 ? (
        <p className="text-xs text-slate-500">
          No GitHub commits or pull requests linked to this issue yet.
        </p>
      ) : (
        <ul className="space-y-2">
          {items.map((ref) => {
            const isPr = ref.referenceType === 'PULL_REQUEST'
            const isMerged = isPr && ref.state?.trim().toLowerCase() === 'merged'
            const safeUrl = getSafeExternalGitHubUrl(ref.url)
            const identifier = formatReferenceIdentifier(ref)

            return (
              <li
                key={ref.id}
                className="flex flex-col gap-1.5 rounded-md border border-slate-200/80 bg-slate-50/60 p-3 text-xs sm:flex-row sm:items-center sm:justify-between"
              >
                <div className="min-w-0 space-y-1">
                  <div className="flex flex-wrap items-center gap-1.5">
                    <Badge variant="outline" className="gap-1">
                      {isMerged ? (
                        <GitMerge className="h-3 w-3 text-emerald-600" aria-hidden="true" />
                      ) : isPr ? (
                        <GitPullRequest className="h-3 w-3 text-indigo-600" aria-hidden="true" />
                      ) : (
                        <GitCommitHorizontal
                          className="h-3 w-3 text-slate-500"
                          aria-hidden="true"
                        />
                      )}
                      <span>{isPr ? 'Pull Request' : 'Commit'}</span>
                    </Badge>

                    <span className="font-mono text-[11px] text-slate-500">{identifier}</span>

                    {isPr && ref.state && (
                      <Badge variant={getPullRequestStateBadgeVariant(ref.state)}>
                        {ref.state}
                      </Badge>
                    )}
                  </div>

                  {ref.title && (
                    <p className="break-words font-medium text-slate-800">{ref.title}</p>
                  )}

                  {ref.authorLogin && (
                    <p className="text-[11px] text-slate-500">by {ref.authorLogin}</p>
                  )}
                </div>

                {safeUrl && (
                  <a
                    href={safeUrl}
                    target="_blank"
                    rel="noopener noreferrer"
                    className="inline-flex shrink-0 items-center gap-1 font-medium text-indigo-600 transition-colors hover:text-indigo-700 hover:underline"
                  >
                    <span>View on GitHub</span>
                    <ExternalLink className="h-3 w-3" aria-hidden="true" />
                  </a>
                )}
              </li>
            )
          })}
        </ul>
      )}
    </section>
  )
}
