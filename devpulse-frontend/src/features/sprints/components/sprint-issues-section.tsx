import { AlertCircle, ListTodo, Plus, RefreshCw, Trash2, User } from 'lucide-react'
import { useState } from 'react'
import { Button, EmptyState, LoadingState } from '@/components/ui'
import { IssuePriorityBadge } from '@/features/issues/components/issue-priority-badge'
import { IssueStatusBadge } from '@/features/issues/components/issue-status-badge'
import { resolveMemberDisplayName } from '@/features/issues/lib/issue-list-helpers'
import { AddSprintIssueDialog } from '@/features/sprints/components/add-sprint-issue-dialog'
import {
  useRemoveIssueFromSprintMutation,
  useSprintIssuesQuery,
} from '@/features/sprints/hooks/use-sprints'
import { formatSprintErrorMessage } from '@/features/sprints/lib/sprint-helpers'
import { ConfirmDialog } from '@/features/workspace/components/confirm-dialog'
import { normalizeApiError } from '@/lib/api-error'
import type { IssueResponse } from '@/types/issue'
import type { SprintResponse } from '@/types/sprint'

export interface SprintIssuesSectionProps {
  workspaceId: string
  projectId: string
  sprint: SprintResponse
  canManageSprints: boolean
  memberNames: ReadonlyMap<string, string>
  onStatusMessage?: (message: string) => void
}

export function SprintIssuesSection({
  workspaceId,
  projectId,
  sprint,
  canManageSprints,
  memberNames,
  onStatusMessage,
}: SprintIssuesSectionProps) {
  const [page, setPage] = useState(0)
  const [isAddOpen, setIsAddOpen] = useState(false)
  const [issueToRemove, setIssueToRemove] = useState<IssueResponse | null>(null)
  const [removeError, setRemoveError] = useState<string | null>(null)

  const sprintIssuesQuery = useSprintIssuesQuery(workspaceId, projectId, sprint.id, {
    page,
    size: 10,
    sort: 'addedAt,DESC',
  })

  const removeIssue = useRemoveIssueFromSprintMutation(workspaceId, projectId, sprint.id)

  const handleConfirmRemove = async () => {
    if (!issueToRemove || removeIssue.isPending) return
    setRemoveError(null)
    try {
      const removedKey = issueToRemove.issueKey
      await removeIssue.mutateAsync(issueToRemove.id)
      setIssueToRemove(null)
      onStatusMessage?.(`Removed ${removedKey} from "${sprint.name}".`)
    } catch (error) {
      setRemoveError(formatSprintErrorMessage(normalizeApiError(error)))
    }
  }

  const pageData = sprintIssuesQuery.data
  const issues = pageData?.content ?? []

  return (
    <div className="mt-4 space-y-3 border-t border-slate-100 pt-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h3 className="flex items-center gap-1.5 text-xs font-semibold uppercase tracking-wide text-slate-500">
          <ListTodo className="h-3.5 w-3.5 text-slate-400" aria-hidden="true" />
          <span>Assigned issues</span>
        </h3>

        {canManageSprints && (
          <Button
            type="button"
            variant="secondary"
            size="sm"
            onClick={() => setIsAddOpen(true)}
          >
            <Plus className="h-3.5 w-3.5" aria-hidden="true" />
            Add issue
          </Button>
        )}
      </div>

      {sprintIssuesQuery.isLoading ? (
        <LoadingState label="Loading sprint issues..." className="py-6" />
      ) : sprintIssuesQuery.isError ? (
        <div
          role="alert"
          className="flex flex-col items-start justify-between gap-3 rounded-md border border-rose-200 bg-rose-50/70 p-3 text-xs text-rose-800 sm:flex-row sm:items-center"
        >
          <div className="flex items-start gap-2">
            <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-rose-600" aria-hidden="true" />
            <span>{normalizeApiError(sprintIssuesQuery.error).message}</span>
          </div>
          <Button
            type="button"
            variant="secondary"
            size="sm"
            onClick={() => void sprintIssuesQuery.refetch()}
            isLoading={sprintIssuesQuery.isFetching}
          >
            <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
            Retry
          </Button>
        </div>
      ) : issues.length === 0 ? (
        <EmptyState
          icon={ListTodo}
          headingLevel="h3"
          title="No issues assigned to this sprint"
          description={
            sprint.status === 'COMPLETED'
              ? 'This completed sprint has no assigned issues.'
              : 'Assign project issues to this sprint to track them here.'
          }
          className="py-6"
        />
      ) : (
        <div className="space-y-3">
          <ul className="divide-y divide-slate-100 rounded-md border border-slate-200/80 bg-slate-50/40">
            {issues.map((issue) => (
              <li
                key={issue.id}
                className="flex flex-col gap-2.5 px-3.5 py-3 sm:flex-row sm:items-center sm:justify-between"
              >
                <div className="min-w-0 flex-1 space-y-1">
                  <div className="flex flex-wrap items-center gap-1.5">
                    <span className="font-mono text-[11px] font-medium text-slate-500">
                      {issue.issueKey}
                    </span>
                    <IssueStatusBadge status={issue.status} />
                    <IssuePriorityBadge priority={issue.priority} />
                    <span className="rounded bg-slate-100 px-1.5 py-0.5 text-[10px] font-medium text-slate-600">
                      {issue.issueType}
                    </span>
                  </div>
                  <p className="break-words text-sm font-medium text-slate-900">{issue.title}</p>
                  <p className="inline-flex items-center gap-1 text-xs text-slate-500">
                    <User className="h-3 w-3 text-slate-400" aria-hidden="true" />
                    <span>{resolveMemberDisplayName(memberNames, issue.assigneeId, 'Unassigned')}</span>
                  </p>
                </div>

                {canManageSprints && (
                  <Button
                    type="button"
                    variant="ghost"
                    size="sm"
                    onClick={() => {
                      setRemoveError(null)
                      setIssueToRemove(issue)
                    }}
                    className="shrink-0 text-rose-600 hover:bg-rose-50 hover:text-rose-700"
                  >
                    <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
                    Remove
                  </Button>
                )}
              </li>
            ))}
          </ul>

          {pageData && pageData.totalPages > 1 && (
            <div className="flex items-center justify-between text-xs text-slate-500">
              <span>
                Page {pageData.page + 1} of {pageData.totalPages} ({pageData.totalElements}{' '}
                {pageData.totalElements === 1 ? 'issue' : 'issues'})
              </span>
              <div className="flex items-center gap-2">
                <Button
                  type="button"
                  variant="secondary"
                  size="sm"
                  disabled={pageData.first || sprintIssuesQuery.isFetching}
                  onClick={() => setPage((prev) => Math.max(0, prev - 1))}
                >
                  Previous
                </Button>
                <Button
                  type="button"
                  variant="secondary"
                  size="sm"
                  disabled={pageData.last || sprintIssuesQuery.isFetching}
                  onClick={() => setPage((prev) => prev + 1)}
                >
                  Next
                </Button>
              </div>
            </div>
          )}
        </div>
      )}

      {canManageSprints && (
        <AddSprintIssueDialog
          workspaceId={workspaceId}
          projectId={projectId}
          sprint={sprint}
          open={isAddOpen}
          onOpenChange={setIsAddOpen}
          onAdded={(issue) => {
            onStatusMessage?.(`Added ${issue.issueKey} to "${sprint.name}".`)
          }}
        />
      )}

      {canManageSprints && (
        <ConfirmDialog
          key={issueToRemove?.id ?? 'remove-sprint-issue-dialog'}
          open={Boolean(issueToRemove)}
          onOpenChange={(open) => {
            if (!open && !removeIssue.isPending) {
              setIssueToRemove(null)
              setRemoveError(null)
            }
          }}
          title="Remove issue from sprint"
          description={
            issueToRemove
              ? `Remove ${issueToRemove.issueKey} ("${issueToRemove.title}") from "${sprint.name}"? This removes only the sprint association; the issue itself and its current status remain intact.`
              : ''
          }
          confirmLabel="Remove from sprint"
          confirmVariant="danger"
          isPending={removeIssue.isPending}
          errorMessage={removeError}
          onConfirm={handleConfirmRemove}
        />
      )}
    </div>
  )
}
