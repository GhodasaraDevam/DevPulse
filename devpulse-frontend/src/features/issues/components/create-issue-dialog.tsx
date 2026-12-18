import { AlertCircle } from 'lucide-react'
import { useState, type FormEvent } from 'react'
import {
  Button,
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
  Input,
  Textarea,
} from '@/components/ui'
import { useCreateIssueMutation } from '@/features/issues/hooks/use-issues'
import {
  buildCreateIssuePayload,
  ISSUE_DESCRIPTION_MAX_LENGTH,
  validateCreateIssueForm,
  type CreateIssueFieldErrors,
} from '@/features/issues/lib/issue-form-helpers'
import { useWorkspaceMembersQuery } from '@/features/workspace/hooks/use-workspaces'
import { normalizeApiError } from '@/lib/api-error'
import type { IssuePriority, IssueResponse, IssueType } from '@/types/issue'

export interface CreateIssueDialogProps {
  workspaceId: string
  projectId: string
  projectName: string
  projectKey: string
  open: boolean
  onOpenChange: (open: boolean) => void
  onCreated?: (issue: IssueResponse) => void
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

export function CreateIssueDialog({
  workspaceId,
  projectId,
  projectName,
  projectKey,
  open,
  onOpenChange,
  onCreated,
}: CreateIssueDialogProps) {
  const createIssue = useCreateIssueMutation(workspaceId, projectId)
  const membersQuery = useWorkspaceMembersQuery(workspaceId, Boolean(workspaceId) && open)

  const [prevOpen, setPrevOpen] = useState(open)
  const [title, setTitle] = useState('')
  const [description, setDescription] = useState('')
  const [issueType, setIssueType] = useState<IssueType>('TASK')
  const [priority, setPriority] = useState<IssuePriority>('MEDIUM')
  const [assigneeId, setAssigneeId] = useState('')
  const [dueDate, setDueDate] = useState('')
  const [fieldErrors, setFieldErrors] = useState<CreateIssueFieldErrors>({})
  const [serverError, setServerError] = useState<string | null>(null)

  const resetForm = () => {
    setTitle('')
    setDescription('')
    setIssueType('TASK')
    setPriority('MEDIUM')
    setAssigneeId('')
    setDueDate('')
    setFieldErrors({})
    setServerError(null)
  }

  if (prevOpen !== open) {
    setPrevOpen(open)
    if (open) {
      resetForm()
    }
  }

  const handleClose = () => {
    if (createIssue.isPending) return
    resetForm()
    onOpenChange(false)
  }

  const handleSubmit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    if (createIssue.isPending || !workspaceId || !projectId) return

    const values = {
      title,
      description,
      issueType,
      priority,
      assigneeId,
      dueDate,
    }

    const validationErrors = validateCreateIssueForm(values)
    if (Object.keys(validationErrors).length > 0) {
      setFieldErrors(validationErrors)
      setServerError(null)
      return
    }

    setFieldErrors({})
    setServerError(null)

    try {
      const created = await createIssue.mutateAsync(buildCreateIssuePayload(values))
      resetForm()
      onOpenChange(false)
      onCreated?.(created)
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

  return (
    <Dialog open={open} onOpenChange={handleClose}>
      <DialogHeader onClose={handleClose}>
        <DialogTitle>New issue</DialogTitle>
        <DialogDescription>
          Create a new issue in{' '}
          <span className="font-medium text-slate-700">{projectName}</span> (
          <span className="font-mono uppercase">{projectKey}</span>). New issues start in BACKLOG
          status.
        </DialogDescription>
      </DialogHeader>

      <form onSubmit={handleSubmit} noValidate>
        <DialogContent className="space-y-4">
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
            <label htmlFor="issue-title" className="block text-xs font-medium text-slate-700">
              Title
            </label>
            <Input
              id="issue-title"
              type="text"
              placeholder="Fix refresh token rotation race condition"
              value={title}
              onChange={(e) => setTitle(e.target.value)}
              error={fieldErrors.title}
              disabled={createIssue.isPending}
              autoFocus
            />
          </div>

          <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
            <div className="space-y-1.5">
              <label htmlFor="issue-type" className="block text-xs font-medium text-slate-700">
                Issue type
              </label>
              <select
                id="issue-type"
                value={issueType}
                onChange={(e) => setIssueType(e.target.value as IssueType)}
                disabled={createIssue.isPending}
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
              <label htmlFor="issue-priority" className="block text-xs font-medium text-slate-700">
                Priority
              </label>
              <select
                id="issue-priority"
                value={priority}
                onChange={(e) => setPriority(e.target.value as IssuePriority)}
                disabled={createIssue.isPending}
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
              <label htmlFor="issue-assignee" className="block text-xs font-medium text-slate-700">
                Assignee <span className="font-normal text-slate-400">(optional)</span>
              </label>
              <select
                id="issue-assignee"
                value={assigneeId}
                onChange={(e) => setAssigneeId(e.target.value)}
                disabled={createIssue.isPending}
                className="h-9 w-full rounded-md border border-slate-200 bg-white px-2.5 text-sm text-slate-900 shadow-xs focus-visible:border-indigo-500 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-indigo-500/20 disabled:cursor-not-allowed disabled:bg-slate-50 disabled:text-slate-500"
              >
                <option value="">
                  {membersQuery.isLoading ? 'Loading members...' : 'Unassigned'}
                </option>
                {members.map((member) => (
                  <option key={member.userId} value={member.userId}>
                    {member.fullName}
                  </option>
                ))}
              </select>
              {membersQuery.isError && (
                <p className="text-[11px] text-amber-600">
                  Unable to load workspace members. You can still create an unassigned issue.
                </p>
              )}
              {fieldErrors.assigneeId && (
                <p className="text-xs text-rose-600">{fieldErrors.assigneeId}</p>
              )}
            </div>

            <div className="space-y-1.5">
              <label htmlFor="issue-due-date" className="block text-xs font-medium text-slate-700">
                Due date <span className="font-normal text-slate-400">(optional)</span>
              </label>
              <Input
                id="issue-due-date"
                type="date"
                value={dueDate}
                onChange={(e) => setDueDate(e.target.value)}
                error={fieldErrors.dueDate}
                disabled={createIssue.isPending}
              />
            </div>
          </div>

          <div className="space-y-1.5">
            <div className="flex items-center justify-between">
              <label
                htmlFor="issue-description"
                className="block text-xs font-medium text-slate-700"
              >
                Description <span className="font-normal text-slate-400">(optional)</span>
              </label>
              <span className="text-[11px] text-slate-400">
                {description.length.toLocaleString()} /{' '}
                {ISSUE_DESCRIPTION_MAX_LENGTH.toLocaleString()}
              </span>
            </div>
            <Textarea
              id="issue-description"
              placeholder="Describe steps to reproduce, acceptance criteria, or context..."
              value={description}
              onChange={(e) => setDescription(e.target.value)}
              error={fieldErrors.description}
              disabled={createIssue.isPending}
            />
          </div>
        </DialogContent>

        <DialogFooter>
          <Button
            type="button"
            variant="secondary"
            onClick={handleClose}
            disabled={createIssue.isPending}
          >
            Cancel
          </Button>
          <Button
            type="submit"
            isLoading={createIssue.isPending}
            disabled={createIssue.isPending}
          >
            {createIssue.isPending ? 'Creating...' : 'Create issue'}
          </Button>
        </DialogFooter>
      </form>
    </Dialog>
  )
}
