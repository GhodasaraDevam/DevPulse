import {
  AlertCircle,
  Calendar,
  CheckCircle2,
  CircleDot,
  Clock,
  Pencil,
  RefreshCw,
  Tag,
  User,
} from 'lucide-react'
import { useMemo, useState, type FormEvent } from 'react'
import {
  Badge,
  Button,
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
  Input,
  LoadingState,
  Textarea,
} from '@/components/ui'
import { IssueGitHubReferencesSection } from '@/features/github/components/issue-github-references-section'
import { IssueActivityTimeline } from '@/features/issues/components/issue-activity-timeline'
import { IssueAttachmentsSection } from '@/features/issues/components/issue-attachments-section'
import { IssueCommentsSection } from '@/features/issues/components/issue-comments-section'
import { IssuePriorityBadge } from '@/features/issues/components/issue-priority-badge'
import { IssueStatusBadge } from '@/features/issues/components/issue-status-badge'
import {
  useIssueQuery,
  useUpdateIssueMutation,
  useUpdateIssueStatusMutation,
} from '@/features/issues/hooks/use-issues'
import {
  buildMemberSummaryMap,
  formatIssueDueDate,
  formatIssueTimestamp,
  getSafeLabelColor,
  resolveMemberSummary,
} from '@/features/issues/lib/issue-detail-helpers'
import {
  buildUpdateIssuePayload,
  getInitialUpdateIssueFormValues,
  hasIssueUpdateChanges,
  ISSUE_DESCRIPTION_MAX_LENGTH,
  validateUpdateIssueForm,
  type CreateIssueFieldErrors,
  type UpdateIssueFormValues,
} from '@/features/issues/lib/issue-form-helpers'
import {
  canTransitionIssueStatus,
  getAllowedIssueStatusTransitions,
  getIssueStatusLabel,
} from '@/features/issues/lib/issue-status-transitions'
import { ConfirmDialog } from '@/features/workspace/components/confirm-dialog'
import { useWorkspaceMembersQuery } from '@/features/workspace/hooks/use-workspaces'
import { normalizeApiError } from '@/lib/api-error'
import type { IssuePriority, IssueStatus, IssueType } from '@/types/issue'

export interface IssueDetailDialogProps {
  workspaceId: string
  projectId: string
  issueId: string | null
  open: boolean
  onOpenChange: (open: boolean) => void
}

const ISSUE_TYPE_OPTIONS: Array<{ value: IssueType; label: string }> = [
  { value: 'TASK', label: 'Task' },
  { value: 'BUG', label: 'Bug' },
  { value: 'FEATURE', label: 'Feature' },
]

const ISSUE_PRIORITY_OPTIONS: Array<{ value: IssuePriority; label: string }> = [
  { value: 'LOW', label: 'Low' },
  { value: 'MEDIUM', label: 'Medium' },
  { value: 'HIGH', label: 'High' },
  { value: 'CRITICAL', label: 'Critical' },
]

export function IssueDetailDialog({
  workspaceId,
  projectId,
  issueId,
  open,
  onOpenChange,
}: IssueDetailDialogProps) {
  const activeIssueId = open && workspaceId && projectId ? issueId : null
  const issueQuery = useIssueQuery(
    open ? workspaceId : null,
    open ? projectId : null,
    activeIssueId,
  )
  const updateIssue = useUpdateIssueMutation(workspaceId, projectId, activeIssueId ?? '')
  const updateIssueStatus = useUpdateIssueStatusMutation(
    workspaceId,
    projectId,
    activeIssueId ?? '',
  )
  const membersQuery = useWorkspaceMembersQuery(workspaceId, Boolean(workspaceId) && open)

  const [prevOpen, setPrevOpen] = useState(open)
  const [prevIssueId, setPrevIssueId] = useState<string | null>(activeIssueId)
  const [isEditing, setIsEditing] = useState(false)
  const [formValues, setFormValues] = useState<UpdateIssueFormValues>({
    title: '',
    description: '',
    issueType: 'TASK',
    priority: 'MEDIUM',
    assigneeId: '',
    dueDate: '',
  })
  const [fieldErrors, setFieldErrors] = useState<CreateIssueFieldErrors>({})
  const [serverError, setServerError] = useState<string | null>(null)
  const [saveSuccessBanner, setSaveSuccessBanner] = useState<string | null>(null)
  const [selectedTargetStatus, setSelectedTargetStatus] = useState<IssueStatus | ''>('')
  const [pendingTransitionStatus, setPendingTransitionStatus] = useState<IssueStatus | null>(null)
  const [statusTransitionError, setStatusTransitionError] = useState<string | null>(null)

  if (prevOpen !== open || prevIssueId !== activeIssueId) {
    setPrevOpen(open)
    setPrevIssueId(activeIssueId)
    setIsEditing(false)
    setFieldErrors({})
    setServerError(null)
    setSaveSuccessBanner(null)
    setSelectedTargetStatus('')
    setPendingTransitionStatus(null)
    setStatusTransitionError(null)
  }

  const memberMap = useMemo(
    () => buildMemberSummaryMap(membersQuery.data),
    [membersQuery.data],
  )

  const issue =
    issueQuery.data && issueQuery.data.id === activeIssueId ? issueQuery.data : undefined

  const normalizedError = issueQuery.isError ? normalizeApiError(issueQuery.error) : null
  const isNotFound = normalizedError?.status === 404

  const reporter = resolveMemberSummary(memberMap, issue?.reporterId, 'Unknown member')
  const assignee = resolveMemberSummary(memberMap, issue?.assigneeId, 'Unassigned')

  const handleClose = () => {
    if (updateIssue.isPending || updateIssueStatus.isPending) return
    setIsEditing(false)
    setFieldErrors({})
    setServerError(null)
    setSaveSuccessBanner(null)
    setSelectedTargetStatus('')
    setPendingTransitionStatus(null)
    setStatusTransitionError(null)
    onOpenChange(false)
  }

  const handleEnterEdit = () => {
    if (!issue || updateIssueStatus.isPending) return
    setFormValues(getInitialUpdateIssueFormValues(issue))
    setFieldErrors({})
    setServerError(null)
    setSaveSuccessBanner(null)
    setSelectedTargetStatus('')
    setPendingTransitionStatus(null)
    setStatusTransitionError(null)
    setIsEditing(true)
  }

  const handleConfirmStatusTransition = async () => {
    if (!issue || !activeIssueId || !pendingTransitionStatus || updateIssueStatus.isPending) {
      return
    }
    if (!canTransitionIssueStatus(issue.status, pendingTransitionStatus)) {
      setStatusTransitionError(
        `Transition from ${getIssueStatusLabel(issue.status)} to ${getIssueStatusLabel(pendingTransitionStatus)} is not allowed.`,
      )
      return
    }

    setStatusTransitionError(null)
    try {
      const updated = await updateIssueStatus.mutateAsync({
        status: pendingTransitionStatus,
      })
      setPendingTransitionStatus(null)
      setSelectedTargetStatus('')
      setSaveSuccessBanner(`Status updated to ${getIssueStatusLabel(updated.status)}`)
    } catch (error) {
      const normalized = normalizeApiError(error)
      if (normalized.status === 409) {
        setStatusTransitionError(
          normalized.message ||
            'This status transition is no longer valid for the issue’s current state.',
        )
      } else {
        setStatusTransitionError(normalized.message)
      }
    }
  }

  const handleCancelEdit = () => {
    if (updateIssue.isPending) return
    setIsEditing(false)
    setFieldErrors({})
    setServerError(null)
  }

  const handleSave = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    if (!issue || !activeIssueId || updateIssue.isPending) return

    const validationErrors = validateUpdateIssueForm(formValues)
    if (Object.keys(validationErrors).length > 0) {
      setFieldErrors(validationErrors)
      setServerError(null)
      return
    }

    const payload = buildUpdateIssuePayload(issue, formValues)
    if (Object.keys(payload).length === 0) {
      return
    }

    setFieldErrors({})
    setServerError(null)

    try {
      await updateIssue.mutateAsync(payload)
      setIsEditing(false)
      setSaveSuccessBanner('Issue updated')
    } catch (error) {
      const normalized = normalizeApiError(error)
      if (Object.keys(normalized.fieldErrors).length > 0) {
        setFieldErrors({
          title: normalized.fieldErrors.title,
          description: normalized.fieldErrors.description,
          issueType: normalized.fieldErrors.issueType,
          priority: normalized.fieldErrors.priority,
          assigneeId: normalized.fieldErrors.assigneeId,
          dueDate: normalized.fieldErrors.dueDate,
        })
      }
      setServerError(normalized.message)
    }
  }

  const members = membersQuery.data ?? []
  const allowedNextStatuses = issue ? getAllowedIssueStatusTransitions(issue.status) : []
  const isDirty = issue ? hasIssueUpdateChanges(issue, formValues) : false
  const hasAssignedMember = Boolean(issue?.assigneeId)
  const assigneeInMembers =
    !issue?.assigneeId || members.some((member) => member.userId === issue.assigneeId)

  return (
    <Dialog open={open} onOpenChange={handleClose}>
      <DialogHeader onClose={handleClose}>
        {issue ? (
          <div className="space-y-2 pr-4">
            <div className="flex flex-wrap items-center gap-2">
              <span className="inline-flex items-center rounded border border-slate-200 bg-slate-50 px-1.5 py-0.5 font-mono text-[11px] font-medium text-slate-700">
                {issue.issueKey}
              </span>
              <Badge variant="outline" className="text-[11px]">
                {issue.issueType}
              </Badge>
              <IssueStatusBadge status={issue.status} />
              <IssuePriorityBadge priority={issue.priority} />
            </div>
            <DialogTitle className="break-words">
              {isEditing ? `Edit ${issue.issueKey}` : issue.title}
            </DialogTitle>
          </div>
        ) : (
          <div className="space-y-1 pr-4">
            <DialogTitle>{isNotFound ? 'Issue not found' : 'Issue details'}</DialogTitle>
            <DialogDescription>
              {issueQuery.isLoading
                ? 'Loading issue information...'
                : isNotFound
                  ? 'This issue does not exist or is no longer accessible.'
                  : 'Read-only issue information'}
            </DialogDescription>
          </div>
        )}
      </DialogHeader>

      {isEditing && issue ? (
        <form onSubmit={handleSave} noValidate>
          <DialogContent className="max-h-[70vh] space-y-4 overflow-y-auto">
            {serverError && (
              <div
                role="alert"
                className="flex items-start gap-2 rounded-md border border-rose-200 bg-rose-50 px-3 py-2 text-xs text-rose-700"
              >
                <AlertCircle className="mt-0.5 h-3.5 w-3.5 shrink-0" aria-hidden="true" />
                <span>{serverError}</span>
              </div>
            )}

            <div className="space-y-1.5">
              <label
                htmlFor="edit-issue-title"
                className="block text-xs font-medium text-slate-700"
              >
                Title
              </label>
              <Input
                id="edit-issue-title"
                type="text"
                value={formValues.title}
                onChange={(e) =>
                  setFormValues((prev) => ({ ...prev, title: e.target.value }))
                }
                error={fieldErrors.title}
                disabled={updateIssue.isPending}
                autoFocus
              />
            </div>

            <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
              <div className="space-y-1.5">
                <label
                  htmlFor="edit-issue-type"
                  className="block text-xs font-medium text-slate-700"
                >
                  Issue type
                </label>
                <select
                  id="edit-issue-type"
                  value={formValues.issueType}
                  onChange={(e) =>
                    setFormValues((prev) => ({
                      ...prev,
                      issueType: e.target.value as IssueType,
                    }))
                  }
                  disabled={updateIssue.isPending}
                  className="h-9 w-full rounded-md border border-slate-200 bg-white px-2.5 text-sm text-slate-900 shadow-xs focus-visible:border-indigo-500 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-indigo-500/20 disabled:cursor-not-allowed disabled:bg-slate-50 disabled:text-slate-500"
                >
                  {ISSUE_TYPE_OPTIONS.map((option) => (
                    <option key={option.value} value={option.value}>
                      {option.label}
                    </option>
                  ))}
                </select>
                {fieldErrors.issueType && (
                  <p className="text-xs text-rose-600">{fieldErrors.issueType}</p>
                )}
              </div>

              <div className="space-y-1.5">
                <label
                  htmlFor="edit-issue-priority"
                  className="block text-xs font-medium text-slate-700"
                >
                  Priority
                </label>
                <select
                  id="edit-issue-priority"
                  value={formValues.priority}
                  onChange={(e) =>
                    setFormValues((prev) => ({
                      ...prev,
                      priority: e.target.value as IssuePriority,
                    }))
                  }
                  disabled={updateIssue.isPending}
                  className="h-9 w-full rounded-md border border-slate-200 bg-white px-2.5 text-sm text-slate-900 shadow-xs focus-visible:border-indigo-500 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-indigo-500/20 disabled:cursor-not-allowed disabled:bg-slate-50 disabled:text-slate-500"
                >
                  {ISSUE_PRIORITY_OPTIONS.map((option) => (
                    <option key={option.value} value={option.value}>
                      {option.label}
                    </option>
                  ))}
                </select>
                {fieldErrors.priority && (
                  <p className="text-xs text-rose-600">{fieldErrors.priority}</p>
                )}
              </div>
            </div>

            <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
              <div className="space-y-1.5">
                <label
                  htmlFor="edit-issue-assignee"
                  className="block text-xs font-medium text-slate-700"
                >
                  Assignee
                </label>
                <select
                  id="edit-issue-assignee"
                  value={formValues.assigneeId}
                  onChange={(e) =>
                    setFormValues((prev) => ({ ...prev, assigneeId: e.target.value }))
                  }
                  disabled={updateIssue.isPending}
                  className="h-9 w-full rounded-md border border-slate-200 bg-white px-2.5 text-sm text-slate-900 shadow-xs focus-visible:border-indigo-500 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-indigo-500/20 disabled:cursor-not-allowed disabled:bg-slate-50 disabled:text-slate-500"
                >
                  {!hasAssignedMember && (
                    <option value="">
                      {membersQuery.isLoading ? 'Loading members...' : 'Unassigned'}
                    </option>
                  )}
                  {!assigneeInMembers && issue.assigneeId && (
                    <option value={issue.assigneeId}>Current assignee (unavailable)</option>
                  )}
                  {members.map((member) => (
                    <option key={member.userId} value={member.userId}>
                      {member.fullName}
                    </option>
                  ))}
                </select>
                {hasAssignedMember && (
                  <p className="text-[11px] text-slate-400">
                    Assigned issues can be reassigned to another member, not unassigned.
                  </p>
                )}
                {fieldErrors.assigneeId && (
                  <p className="text-xs text-rose-600">{fieldErrors.assigneeId}</p>
                )}
              </div>

              <div className="space-y-1.5">
                <label
                  htmlFor="edit-issue-due-date"
                  className="block text-xs font-medium text-slate-700"
                >
                  Due date
                </label>
                <Input
                  id="edit-issue-due-date"
                  type="date"
                  value={formValues.dueDate}
                  onChange={(e) =>
                    setFormValues((prev) => ({ ...prev, dueDate: e.target.value }))
                  }
                  error={fieldErrors.dueDate}
                  disabled={updateIssue.isPending}
                />
                {issue.dueDate && (
                  <p className="text-[11px] text-slate-400">
                    Existing due dates can be changed, not cleared.
                  </p>
                )}
              </div>
            </div>

            <div className="space-y-1.5">
              <div className="flex items-center justify-between">
                <label
                  htmlFor="edit-issue-description"
                  className="block text-xs font-medium text-slate-700"
                >
                  Description <span className="font-normal text-slate-400">(optional)</span>
                </label>
                <span className="text-[11px] text-slate-400">
                  {formValues.description.length.toLocaleString()} /{' '}
                  {ISSUE_DESCRIPTION_MAX_LENGTH.toLocaleString()}
                </span>
              </div>
              <Textarea
                id="edit-issue-description"
                placeholder="Describe steps to reproduce, acceptance criteria, or context..."
                value={formValues.description}
                onChange={(e) =>
                  setFormValues((prev) => ({ ...prev, description: e.target.value }))
                }
                error={fieldErrors.description}
                disabled={updateIssue.isPending}
              />
            </div>
          </DialogContent>

          <DialogFooter className="justify-between">
            <span className="text-xs text-slate-400">
              {!isDirty ? 'No changes to save' : ''}
            </span>
            <div className="flex items-center gap-2">
              <Button
                type="button"
                variant="secondary"
                onClick={handleCancelEdit}
                disabled={updateIssue.isPending}
              >
                Cancel
              </Button>
              <Button
                type="submit"
                isLoading={updateIssue.isPending}
                disabled={updateIssue.isPending || !isDirty}
              >
                {updateIssue.isPending ? 'Saving...' : 'Save changes'}
              </Button>
            </div>
          </DialogFooter>
        </form>
      ) : (
        <>
          <DialogContent className="max-h-[70vh] space-y-5 overflow-y-auto">
            {saveSuccessBanner && (
              <div
                role="status"
                className="flex items-center gap-2 rounded-md border border-emerald-200 bg-emerald-50 px-3 py-2 text-xs font-medium text-emerald-800"
              >
                <CheckCircle2 className="h-3.5 w-3.5 shrink-0 text-emerald-600" aria-hidden="true" />
                <span>{saveSuccessBanner}</span>
              </div>
            )}

            {issueQuery.isLoading ? (
              <LoadingState label="Loading issue details..." className="py-8" />
            ) : issueQuery.isError ? (
              <div className="flex flex-col items-center justify-center gap-3 py-8 text-center">
                <div
                  className={
                    isNotFound
                      ? 'flex h-10 w-10 items-center justify-center rounded-lg border border-slate-200 bg-slate-50 text-slate-500'
                      : 'flex h-10 w-10 items-center justify-center rounded-lg border border-rose-200 bg-rose-50 text-rose-600'
                  }
                >
                  {isNotFound ? (
                    <CircleDot className="h-5 w-5" aria-hidden="true" />
                  ) : (
                    <AlertCircle className="h-5 w-5" aria-hidden="true" />
                  )}
                </div>
                <div className="space-y-1">
                  <p className="text-sm font-semibold text-slate-900">
                    {isNotFound ? 'Issue not found' : 'Unable to load issue'}
                  </p>
                  <p className="max-w-sm text-xs text-slate-500">
                    {isNotFound
                      ? 'This issue may have been deleted or you no longer have access to it.'
                      : normalizedError?.message}
                  </p>
                </div>
                {!isNotFound && (
                  <Button
                    type="button"
                    variant="secondary"
                    size="sm"
                    onClick={() => void issueQuery.refetch()}
                    isLoading={issueQuery.isFetching}
                    disabled={issueQuery.isFetching}
                  >
                    <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
                    Retry
                  </Button>
                )}
              </div>
            ) : issue ? (
              <>
                <section className="space-y-2 rounded-md border border-slate-200/80 bg-slate-50/50 p-3">
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <h3 className="text-xs font-medium uppercase tracking-wide text-slate-500">
                      Status
                    </h3>
                    <IssueStatusBadge status={issue.status} />
                  </div>

                  {allowedNextStatuses.length === 0 ? (
                    <p className="text-xs text-slate-500">No transitions available.</p>
                  ) : (
                    <div className="flex flex-col gap-2 sm:flex-row sm:items-center">
                      <select
                        aria-label="Target status"
                        value={selectedTargetStatus}
                        onChange={(e) =>
                          setSelectedTargetStatus(e.target.value as IssueStatus | '')
                        }
                        disabled={updateIssueStatus.isPending}
                        className="h-8 flex-1 rounded-md border border-slate-200 bg-white px-2.5 text-xs text-slate-900 shadow-xs focus-visible:border-indigo-500 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-indigo-500/20 disabled:cursor-not-allowed disabled:bg-slate-50 disabled:text-slate-500"
                      >
                        <option value="">Select next status...</option>
                        {allowedNextStatuses.map((targetStatus) => (
                          <option key={targetStatus} value={targetStatus}>
                            {getIssueStatusLabel(targetStatus)}
                          </option>
                        ))}
                      </select>
                      <Button
                        type="button"
                        variant="secondary"
                        size="sm"
                        disabled={!selectedTargetStatus || updateIssueStatus.isPending}
                        onClick={() => {
                          if (!selectedTargetStatus) return
                          setStatusTransitionError(null)
                          setPendingTransitionStatus(selectedTargetStatus)
                        }}
                      >
                        Update status
                      </Button>
                    </div>
                  )}
                </section>

                <section className="space-y-1.5">
                  <h3 className="text-xs font-medium uppercase tracking-wide text-slate-400">
                    Description
                  </h3>
                  <p className="whitespace-pre-wrap break-words rounded-md border border-slate-100 bg-slate-50/60 p-3 text-sm leading-relaxed text-slate-700">
                    {issue.description || 'No description provided.'}
                  </p>
                </section>

                <section className="grid grid-cols-1 gap-3 border-t border-slate-100 pt-4 text-xs sm:grid-cols-2">
                  <div className="space-y-1">
                    <span className="flex items-center gap-1.5 text-slate-500">
                      <User className="h-3.5 w-3.5 text-slate-400" aria-hidden="true" />
                      Assignee
                    </span>
                    <p className="font-medium text-slate-900">{assignee.name}</p>
                    {assignee.email && (
                      <p className="text-[11px] text-slate-500">{assignee.email}</p>
                    )}
                  </div>

                  <div className="space-y-1">
                    <span className="flex items-center gap-1.5 text-slate-500">
                      <User className="h-3.5 w-3.5 text-slate-400" aria-hidden="true" />
                      Reporter
                    </span>
                    <p className="font-medium text-slate-900">{reporter.name}</p>
                    {reporter.email && (
                      <p className="text-[11px] text-slate-500">{reporter.email}</p>
                    )}
                  </div>

                  <div className="space-y-1">
                    <span className="flex items-center gap-1.5 text-slate-500">
                      <Clock className="h-3.5 w-3.5 text-slate-400" aria-hidden="true" />
                      Due date
                    </span>
                    <p className="font-medium text-slate-900">
                      {formatIssueDueDate(issue.dueDate)}
                    </p>
                  </div>

                  <div className="space-y-1">
                    <span className="flex items-center gap-1.5 text-slate-500">
                      <Calendar className="h-3.5 w-3.5 text-slate-400" aria-hidden="true" />
                      Created
                    </span>
                    <p className="font-medium text-slate-900">
                      {formatIssueTimestamp(issue.createdAt)}
                    </p>
                  </div>

                  <div className="space-y-1 sm:col-span-2">
                    <span className="flex items-center gap-1.5 text-slate-500">
                      <Calendar className="h-3.5 w-3.5 text-slate-400" aria-hidden="true" />
                      Last updated
                    </span>
                    <p className="font-medium text-slate-900">
                      {formatIssueTimestamp(issue.updatedAt)}
                    </p>
                  </div>
                </section>

                <section className="space-y-2 border-t border-slate-100 pt-4">
                  <h3 className="flex items-center gap-1.5 text-xs font-medium uppercase tracking-wide text-slate-400">
                    <Tag className="h-3.5 w-3.5" aria-hidden="true" />
                    Labels
                  </h3>
                  {issue.labels.length === 0 ? (
                    <p className="text-xs text-slate-500">No labels</p>
                  ) : (
                    <div className="flex flex-wrap gap-1.5">
                      {issue.labels.map((label) => {
                        const safeColor = getSafeLabelColor(label.color)
                        return (
                          <Badge key={label.id} variant="outline" className="gap-1.5">
                            {safeColor && (
                              <span
                                className="h-2 w-2 rounded-full"
                                style={{ backgroundColor: safeColor }}
                                aria-hidden="true"
                              />
                            )}
                            <span>{label.name}</span>
                          </Badge>
                        )
                      })}
                    </div>
                  )}
                </section>

                <IssueGitHubReferencesSection
                  workspaceId={workspaceId}
                  projectId={projectId}
                  issueId={issue.id}
                />

                <IssueAttachmentsSection
                  workspaceId={workspaceId}
                  projectId={projectId}
                  issueId={issue.id}
                />

                <IssueCommentsSection
                  workspaceId={workspaceId}
                  projectId={projectId}
                  issueId={issue.id}
                />

                <IssueActivityTimeline
                  workspaceId={workspaceId}
                  projectId={projectId}
                  issueId={issue.id}
                />
              </>
            ) : null}
          </DialogContent>

          <DialogFooter>
            {issue && (
              <Button type="button" variant="secondary" onClick={handleEnterEdit}>
                <Pencil className="h-3.5 w-3.5" aria-hidden="true" />
                Edit
              </Button>
            )}
            <Button type="button" variant="secondary" onClick={handleClose}>
              Close
            </Button>
          </DialogFooter>

          {issue && pendingTransitionStatus && (
            <ConfirmDialog
              open={Boolean(pendingTransitionStatus)}
              onOpenChange={(nextOpen) => {
                if (!nextOpen && !updateIssueStatus.isPending) {
                  setPendingTransitionStatus(null)
                  setStatusTransitionError(null)
                  setSelectedTargetStatus('')
                }
              }}
              title="Change issue status"
              description={`Change status of ${issue.issueKey} from ${getIssueStatusLabel(issue.status)} to ${getIssueStatusLabel(pendingTransitionStatus)}? This updates the issue's workflow status.`}
              confirmLabel="Confirm transition"
              confirmVariant="primary"
              isPending={updateIssueStatus.isPending}
              errorMessage={statusTransitionError}
              onConfirm={handleConfirmStatusTransition}
            />
          )}
        </>
      )}
    </Dialog>
  )
}
