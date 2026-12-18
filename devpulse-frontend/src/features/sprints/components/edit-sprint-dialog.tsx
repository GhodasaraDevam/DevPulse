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
import { useUpdateSprintMutation } from '@/features/sprints/hooks/use-sprints'
import {
  buildUpdateSprintPayload,
  getInitialUpdateSprintFormValues,
  hasSprintUpdateChanges,
  validateSprintForm,
  type SprintFieldErrors,
  type SprintFormValues,
} from '@/features/sprints/lib/sprint-form-helpers'
import {
  formatSprintErrorMessage,
  getAvailableSprintActions,
} from '@/features/sprints/lib/sprint-helpers'
import { normalizeApiError } from '@/lib/api-error'
import type { SprintResponse } from '@/types/sprint'

export interface EditSprintDialogProps {
  workspaceId: string
  projectId: string
  sprint: SprintResponse
  open: boolean
  onOpenChange: (open: boolean) => void
  onUpdated?: (sprint: SprintResponse) => void
}

export function EditSprintDialog({
  workspaceId,
  projectId,
  sprint,
  open,
  onOpenChange,
  onUpdated,
}: EditSprintDialogProps) {
  const updateSprint = useUpdateSprintMutation(workspaceId, projectId)
  const actions = getAvailableSprintActions(sprint.status)

  const [values, setValues] = useState<SprintFormValues>(() =>
    getInitialUpdateSprintFormValues(sprint),
  )
  const [fieldErrors, setFieldErrors] = useState<SprintFieldErrors>({})
  const [serverError, setServerError] = useState<string | null>(null)

  const handleClose = () => {
    if (updateSprint.isPending) return
    setValues(getInitialUpdateSprintFormValues(sprint))
    setFieldErrors({})
    setServerError(null)
    onOpenChange(false)
  }

  const handleSubmit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    if (updateSprint.isPending) return

    const validationErrors = validateSprintForm(values, {
      validateDates: actions.canEditDates,
    })
    if (Object.keys(validationErrors).length > 0) {
      setFieldErrors(validationErrors)
      setServerError(null)
      return
    }

    if (!hasSprintUpdateChanges(sprint, values)) {
      onOpenChange(false)
      return
    }

    setFieldErrors({})
    setServerError(null)

    try {
      const updated = await updateSprint.mutateAsync({
        sprintId: sprint.id,
        payload: buildUpdateSprintPayload(sprint, values),
      })
      onOpenChange(false)
      onUpdated?.(updated)
    } catch (error) {
      const normalized = normalizeApiError(error)
      if (Object.keys(normalized.fieldErrors).length > 0) {
        setFieldErrors({
          name: normalized.fieldErrors.name,
          goal: normalized.fieldErrors.goal,
          startDate: normalized.fieldErrors.startDate,
          endDate: normalized.fieldErrors.endDate,
        })
      }
      setServerError(formatSprintErrorMessage(normalized))
    }
  }

  return (
    <Dialog open={open} onOpenChange={handleClose}>
      <DialogHeader onClose={handleClose}>
        <DialogTitle>Edit sprint</DialogTitle>
        <DialogDescription>
          {actions.canEditDates
            ? 'Update sprint details, goal, and scheduled dates.'
            : 'Completed sprint dates are locked. You can still update the sprint name and goal.'}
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
            <label htmlFor="edit-sprint-name" className="block text-xs font-medium text-slate-700">
              Sprint name
            </label>
            <Input
              id="edit-sprint-name"
              type="text"
              value={values.name}
              onChange={(e) => setValues((prev) => ({ ...prev, name: e.target.value }))}
              error={fieldErrors.name}
              disabled={updateSprint.isPending}
              autoFocus
            />
          </div>

          <div className="space-y-1.5">
            <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
              <div className="space-y-1.5">
                <label
                  htmlFor="edit-sprint-start"
                  className="block text-xs font-medium text-slate-700"
                >
                  Start date
                </label>
                <Input
                  id="edit-sprint-start"
                  type="date"
                  value={values.startDate}
                  onChange={(e) => setValues((prev) => ({ ...prev, startDate: e.target.value }))}
                  error={fieldErrors.startDate}
                  disabled={updateSprint.isPending || !actions.canEditDates}
                  readOnly={!actions.canEditDates}
                />
              </div>

              <div className="space-y-1.5">
                <label
                  htmlFor="edit-sprint-end"
                  className="block text-xs font-medium text-slate-700"
                >
                  End date
                </label>
                <Input
                  id="edit-sprint-end"
                  type="date"
                  value={values.endDate}
                  onChange={(e) => setValues((prev) => ({ ...prev, endDate: e.target.value }))}
                  error={fieldErrors.endDate}
                  disabled={updateSprint.isPending || !actions.canEditDates}
                  readOnly={!actions.canEditDates}
                />
              </div>
            </div>
            {!actions.canEditDates && (
              <p className="text-[11px] text-slate-500">
                Start and end dates cannot be edited after a sprint is completed.
              </p>
            )}
          </div>

          <div className="space-y-1.5">
            <label htmlFor="edit-sprint-goal" className="block text-xs font-medium text-slate-700">
              Goal <span className="font-normal text-slate-400">(optional)</span>
            </label>
            <Textarea
              id="edit-sprint-goal"
              placeholder="Deliver sprint planning and backlog workflows..."
              value={values.goal}
              onChange={(e) => setValues((prev) => ({ ...prev, goal: e.target.value }))}
              error={fieldErrors.goal}
              disabled={updateSprint.isPending}
              rows={3}
            />
          </div>
        </DialogContent>

        <DialogFooter>
          <Button
            type="button"
            variant="secondary"
            onClick={handleClose}
            disabled={updateSprint.isPending}
          >
            Cancel
          </Button>
          <Button
            type="submit"
            isLoading={updateSprint.isPending}
            disabled={updateSprint.isPending}
          >
            Save changes
          </Button>
        </DialogFooter>
      </form>
    </Dialog>
  )
}
