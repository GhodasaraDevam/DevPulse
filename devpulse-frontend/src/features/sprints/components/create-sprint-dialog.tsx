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
import { useCreateSprintMutation } from '@/features/sprints/hooks/use-sprints'
import {
  buildCreateSprintPayload,
  validateSprintForm,
  type SprintFieldErrors,
  type SprintFormValues,
} from '@/features/sprints/lib/sprint-form-helpers'
import { formatSprintErrorMessage } from '@/features/sprints/lib/sprint-helpers'
import { normalizeApiError } from '@/lib/api-error'
import type { SprintResponse } from '@/types/sprint'

export interface CreateSprintDialogProps {
  workspaceId: string
  projectId: string
  open: boolean
  onOpenChange: (open: boolean) => void
  onCreated?: (sprint: SprintResponse) => void
}

const INITIAL_VALUES: SprintFormValues = {
  name: '',
  goal: '',
  startDate: '',
  endDate: '',
}

export function CreateSprintDialog({
  workspaceId,
  projectId,
  open,
  onOpenChange,
  onCreated,
}: CreateSprintDialogProps) {
  const createSprint = useCreateSprintMutation(workspaceId, projectId)

  const [values, setValues] = useState<SprintFormValues>(INITIAL_VALUES)
  const [fieldErrors, setFieldErrors] = useState<SprintFieldErrors>({})
  const [serverError, setServerError] = useState<string | null>(null)

  const resetForm = () => {
    setValues(INITIAL_VALUES)
    setFieldErrors({})
    setServerError(null)
  }

  const handleClose = () => {
    if (createSprint.isPending) return
    resetForm()
    onOpenChange(false)
  }

  const handleSubmit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    if (createSprint.isPending) return

    const validationErrors = validateSprintForm(values)
    if (Object.keys(validationErrors).length > 0) {
      setFieldErrors(validationErrors)
      setServerError(null)
      return
    }

    setFieldErrors({})
    setServerError(null)

    try {
      const created = await createSprint.mutateAsync(buildCreateSprintPayload(values))
      resetForm()
      onOpenChange(false)
      onCreated?.(created)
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
        <DialogTitle>Plan sprint</DialogTitle>
        <DialogDescription>
          Create a new sprint in PLANNED status for this project.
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
            <label htmlFor="create-sprint-name" className="block text-xs font-medium text-slate-700">
              Sprint name
            </label>
            <Input
              id="create-sprint-name"
              type="text"
              placeholder="Sprint 14"
              value={values.name}
              onChange={(e) => setValues((prev) => ({ ...prev, name: e.target.value }))}
              error={fieldErrors.name}
              disabled={createSprint.isPending}
              autoFocus
            />
          </div>

          <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
            <div className="space-y-1.5">
              <label
                htmlFor="create-sprint-start"
                className="block text-xs font-medium text-slate-700"
              >
                Start date
              </label>
              <Input
                id="create-sprint-start"
                type="date"
                value={values.startDate}
                onChange={(e) => setValues((prev) => ({ ...prev, startDate: e.target.value }))}
                error={fieldErrors.startDate}
                disabled={createSprint.isPending}
              />
            </div>

            <div className="space-y-1.5">
              <label
                htmlFor="create-sprint-end"
                className="block text-xs font-medium text-slate-700"
              >
                End date
              </label>
              <Input
                id="create-sprint-end"
                type="date"
                value={values.endDate}
                onChange={(e) => setValues((prev) => ({ ...prev, endDate: e.target.value }))}
                error={fieldErrors.endDate}
                disabled={createSprint.isPending}
              />
            </div>
          </div>

          <div className="space-y-1.5">
            <label htmlFor="create-sprint-goal" className="block text-xs font-medium text-slate-700">
              Goal <span className="font-normal text-slate-400">(optional)</span>
            </label>
            <Textarea
              id="create-sprint-goal"
              placeholder="Deliver sprint planning and backlog workflows..."
              value={values.goal}
              onChange={(e) => setValues((prev) => ({ ...prev, goal: e.target.value }))}
              error={fieldErrors.goal}
              disabled={createSprint.isPending}
              rows={3}
            />
          </div>
        </DialogContent>

        <DialogFooter>
          <Button
            type="button"
            variant="secondary"
            onClick={handleClose}
            disabled={createSprint.isPending}
          >
            Cancel
          </Button>
          <Button
            type="submit"
            isLoading={createSprint.isPending}
            disabled={createSprint.isPending}
          >
            Create sprint
          </Button>
        </DialogFooter>
      </form>
    </Dialog>
  )
}
