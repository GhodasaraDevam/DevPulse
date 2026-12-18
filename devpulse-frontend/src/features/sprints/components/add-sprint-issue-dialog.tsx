import { AlertCircle, Plus, RefreshCw, Search } from 'lucide-react'
import { useState } from 'react'
import {
  Button,
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
  EmptyState,
  Input,
  LoadingState,
} from '@/components/ui'
import { IssuePriorityBadge } from '@/features/issues/components/issue-priority-badge'
import { IssueStatusBadge } from '@/features/issues/components/issue-status-badge'
import { useIssuesQuery } from '@/features/issues/hooks/use-issues'
import {
  useAddIssueToSprintMutation,
  useAssignedSprintIssueIdsQuery,
} from '@/features/sprints/hooks/use-sprints'
import { formatSprintErrorMessage } from '@/features/sprints/lib/sprint-helpers'
import { normalizeApiError } from '@/lib/api-error'
import type { IssueResponse, IssueStatus } from '@/types/issue'
import type { SprintResponse } from '@/types/sprint'

export interface AddSprintIssueDialogProps {
  workspaceId: string
  projectId: string
  sprint: SprintResponse
  open: boolean
  onOpenChange: (open: boolean) => void
  onAdded?: (issue: IssueResponse) => void
}

const ISSUE_STATUS_OPTIONS: Array<{ value: '' | IssueStatus; label: string }> = [
  { value: '', label: 'All statuses' },
  { value: 'BACKLOG', label: 'Backlog' },
  { value: 'TODO', label: 'To Do' },
  { value: 'IN_PROGRESS', label: 'In Progress' },
  { value: 'IN_REVIEW', label: 'In Review' },
  { value: 'DONE', label: 'Done' },
  { value: 'CANCELLED', label: 'Cancelled' },
]

export function AddSprintIssueDialog({
  workspaceId,
  projectId,
  sprint,
  open,
  onOpenChange,
  onAdded,
}: AddSprintIssueDialogProps) {
  const [searchInput, setSearchInput] = useState('')
  const [statusFilter, setStatusFilter] = useState<'' | IssueStatus>('')
  const [page, setPage] = useState(0)
  const [addingIssueId, setAddingIssueId] = useState<string | null>(null)
  const [actionError, setActionError] = useState<string | null>(null)

  const assignedIdsQuery = useAssignedSprintIssueIdsQuery(workspaceId, projectId, open)
  const issuesQuery = useIssuesQuery(
    open ? workspaceId : null,
    open ? projectId : null,
    {
      page,
      size: 20,
      sort: 'createdAt,DESC',
      ...(statusFilter ? { status: statusFilter } : {}),
      ...(searchInput.trim() ? { search: searchInput.trim() } : {}),
    },
  )

  const addIssue = useAddIssueToSprintMutation(workspaceId, projectId, sprint.id)

  const handleClose = () => {
    if (addIssue.isPending) return
    setActionError(null)
    onOpenChange(false)
  }

  const handleAdd = async (issue: IssueResponse) => {
    if (addIssue.isPending) return
    setActionError(null)
    setAddingIssueId(issue.id)
    try {
      await addIssue.mutateAsync(issue.id)
      onAdded?.(issue)
    } catch (error) {
      setActionError(formatSprintErrorMessage(normalizeApiError(error)))
    } finally {
      setAddingIssueId(null)
    }
  }

  const assignedIds = assignedIdsQuery.data
  const pageData = issuesQuery.data
  const allIssues = pageData?.content ?? []
  const availableIssues = assignedIds
    ? allIssues.filter((issue) => !assignedIds.has(issue.id))
    : []

  const isLoading = assignedIdsQuery.isLoading || issuesQuery.isLoading
  const isError = assignedIdsQuery.isError || issuesQuery.isError
  const errorMessage = assignedIdsQuery.isError
    ? normalizeApiError(assignedIdsQuery.error).message
    : issuesQuery.isError
      ? normalizeApiError(issuesQuery.error).message
      : null

  return (
    <Dialog open={open} onOpenChange={handleClose}>
      <DialogHeader onClose={handleClose}>
        <DialogTitle>Add issues to {sprint.name}</DialogTitle>
        <DialogDescription>
          Only project issues not currently assigned to any sprint (including completed sprints) are
          shown. Assigning an issue does not change its status.
        </DialogDescription>
      </DialogHeader>

      <DialogContent className="space-y-4">
        {actionError && (
          <div
            role="alert"
            className="flex items-start gap-2 rounded-md border border-rose-200 bg-rose-50 px-3 py-2 text-xs text-rose-700"
          >
            <AlertCircle className="mt-0.5 h-3.5 w-3.5 shrink-0" aria-hidden="true" />
            <span>{actionError}</span>
          </div>
        )}

        <div className="flex flex-col gap-2 sm:flex-row">
          <div className="relative min-w-0 flex-1">
            <Search
              className="pointer-events-none absolute left-2.5 top-2.5 h-3.5 w-3.5 text-slate-400"
              aria-hidden="true"
            />
            <Input
              aria-label="Search project issues"
              type="text"
              placeholder="Search issues..."
              value={searchInput}
              onChange={(e) => {
                setSearchInput(e.target.value)
                setPage(0)
              }}
              className="pl-8"
              disabled={addIssue.isPending}
            />
          </div>
          <select
            aria-label="Filter candidate issues by status"
            value={statusFilter}
            onChange={(e) => {
              setStatusFilter(e.target.value as '' | IssueStatus)
              setPage(0)
            }}
            disabled={addIssue.isPending}
            className="h-9 rounded-md border border-slate-200 bg-white px-2.5 text-xs text-slate-900 focus:border-indigo-500 focus:outline-none focus:ring-2 focus:ring-indigo-500/20"
          >
            {ISSUE_STATUS_OPTIONS.map((option) => (
              <option key={option.label} value={option.value}>
                {option.label}
              </option>
            ))}
          </select>
        </div>

        {isLoading ? (
          <LoadingState label="Discovering unassigned issues..." className="py-8" />
        ) : isError ? (
          <div className="flex flex-col items-center justify-center gap-3 rounded-md border border-rose-200 bg-rose-50/50 p-6 text-center">
            <AlertCircle className="h-5 w-5 text-rose-600" aria-hidden="true" />
            <p className="text-xs text-rose-700">{errorMessage}</p>
            <Button
              type="button"
              variant="secondary"
              size="sm"
              onClick={() => {
                void assignedIdsQuery.refetch()
                void issuesQuery.refetch()
              }}
            >
              <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
              Retry
            </Button>
          </div>
        ) : availableIssues.length === 0 ? (
          <EmptyState
            icon={Plus}
            headingLevel="h3"
            title="No unassigned issues on this page"
            description={
              allIssues.length > 0
                ? 'All issues on this page are already assigned to a sprint. Check another page or remove an issue from a sprint first.'
                : 'No project issues match your current search or filter.'
            }
            className="py-8"
          />
        ) : (
          <ul className="max-h-72 divide-y divide-slate-100 overflow-y-auto rounded-md border border-slate-200/80">
            {availableIssues.map((issue) => {
              const isAddingThis = addIssue.isPending && addingIssueId === issue.id
              return (
                <li
                  key={issue.id}
                  className="flex flex-col gap-2 px-3 py-2.5 sm:flex-row sm:items-center sm:justify-between"
                >
                  <div className="min-w-0 flex-1 space-y-1">
                    <div className="flex flex-wrap items-center gap-1.5">
                      <span className="font-mono text-[11px] font-medium text-slate-500">
                        {issue.issueKey}
                      </span>
                      <IssueStatusBadge status={issue.status} />
                      <IssuePriorityBadge priority={issue.priority} />
                    </div>
                    <p className="truncate text-xs font-medium text-slate-900">{issue.title}</p>
                  </div>
                  <Button
                    type="button"
                    size="sm"
                    variant="secondary"
                    isLoading={isAddingThis}
                    disabled={addIssue.isPending}
                    onClick={() => void handleAdd(issue)}
                    className="shrink-0"
                  >
                    <Plus className="h-3.5 w-3.5" aria-hidden="true" />
                    Add
                  </Button>
                </li>
              )
            })}
          </ul>
        )}

        {pageData && pageData.totalPages > 1 && (
          <div className="flex items-center justify-between border-t border-slate-100 pt-2 text-xs text-slate-500">
            <span>
              Page {pageData.page + 1} of {pageData.totalPages}
            </span>
            <div className="flex items-center gap-2">
              <Button
                type="button"
                variant="secondary"
                size="sm"
                disabled={pageData.first || issuesQuery.isFetching || addIssue.isPending}
                onClick={() => setPage((prev) => Math.max(0, prev - 1))}
              >
                Previous
              </Button>
              <Button
                type="button"
                variant="secondary"
                size="sm"
                disabled={pageData.last || issuesQuery.isFetching || addIssue.isPending}
                onClick={() => setPage((prev) => prev + 1)}
              >
                Next
              </Button>
            </div>
          </div>
        )}
      </DialogContent>

      <DialogFooter>
        <Button type="button" variant="secondary" onClick={handleClose} disabled={addIssue.isPending}>
          Done
        </Button>
      </DialogFooter>
    </Dialog>
  )
}
