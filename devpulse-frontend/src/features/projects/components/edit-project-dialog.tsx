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
import { useUpdateProjectMutation } from '@/features/projects/hooks/use-projects'
import { normalizeApiError } from '@/lib/api-error'
import type { ProjectResponse } from '@/types/project'

export interface EditProjectDialogProps {
  workspaceId: string
  project: ProjectResponse
  open: boolean
  onOpenChange: (open: boolean) => void
}

interface EditProjectFieldErrors {
  name?: string
  description?: string
}

function validateEditProjectForm(name: string, description: string): EditProjectFieldErrors {
  const errors: EditProjectFieldErrors = {}
  const trimmedName = name.trim()

  if (!trimmedName) {
    errors.name = 'Project name is required'
  } else if (trimmedName.length < 2 || trimmedName.length > 150) {
    errors.name = 'Project name must be between 2 and 150 characters'
  }

  if (description.length > 4000) {
    errors.description = 'Description must not exceed 4000 characters'
  }

  return errors
}

export function EditProjectDialog({
  workspaceId,
  project,
  open,
  onOpenChange,
}: EditProjectDialogProps) {
  const updateProject = useUpdateProjectMutation(workspaceId, project.id)

  const [prevOpen, setPrevOpen] = useState(open)
  const [name, setName] = useState(project.name)
  const [description, setDescription] = useState(project.description ?? '')
  const [fieldErrors, setFieldErrors] = useState<EditProjectFieldErrors>({})
  const [serverError, setServerError] = useState<string | null>(null)

  if (prevOpen !== open) {
    setPrevOpen(open)
    if (open) {
      setName(project.name)
      setDescription(project.description ?? '')
      setFieldErrors({})
      setServerError(null)
    }
  }

  const handleClose = () => {
    if (updateProject.isPending) return
    onOpenChange(false)
  }

  const handleSubmit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    if (updateProject.isPending) return

    const validationErrors = validateEditProjectForm(name, description)
    if (Object.keys(validationErrors).length > 0) {
      setFieldErrors(validationErrors)
      setServerError(null)
      return
    }

    setFieldErrors({})
    setServerError(null)

    try {
      await updateProject.mutateAsync({
        name: name.trim(),
        description: description.trim(),
      })
      onOpenChange(false)
    } catch (error) {
      const normalized = normalizeApiError(error)
      if (Object.keys(normalized.fieldErrors).length > 0) {
        setFieldErrors({
          name: normalized.fieldErrors.name,
          description: normalized.fieldErrors.description,
        })
      }
      setServerError(normalized.message)
    }
  }

  return (
    <Dialog open={open} onOpenChange={handleClose}>
      <DialogHeader onClose={handleClose}>
        <DialogTitle>Edit project</DialogTitle>
        <DialogDescription>
          Update the project name or description. Project keys cannot be changed.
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
            <label htmlFor="edit-project-key" className="block text-xs font-medium text-slate-700">
              Project key
            </label>
            <Input
              id="edit-project-key"
              type="text"
              value={project.projectKey}
              readOnly
              disabled
              className="bg-slate-50 font-mono uppercase text-slate-500"
            />
          </div>

          <div className="space-y-1.5">
            <label htmlFor="edit-project-name" className="block text-xs font-medium text-slate-700">
              Project name
            </label>
            <Input
              id="edit-project-name"
              type="text"
              placeholder="Authentication Service"
              value={name}
              onChange={(e) => setName(e.target.value)}
              error={fieldErrors.name}
              disabled={updateProject.isPending}
              autoFocus
            />
          </div>

          <div className="space-y-1.5">
            <label
              htmlFor="edit-project-description"
              className="block text-xs font-medium text-slate-700"
            >
              Description <span className="font-normal text-slate-400">(optional)</span>
            </label>
            <Textarea
              id="edit-project-description"
              placeholder="Briefly describe the scope of this project..."
              value={description}
              onChange={(e) => setDescription(e.target.value)}
              error={fieldErrors.description}
              disabled={updateProject.isPending}
            />
          </div>
        </DialogContent>

        <DialogFooter>
          <Button
            type="button"
            variant="secondary"
            onClick={handleClose}
            disabled={updateProject.isPending}
          >
            Cancel
          </Button>
          <Button
            type="submit"
            isLoading={updateProject.isPending}
            disabled={updateProject.isPending}
          >
            {updateProject.isPending ? 'Saving...' : 'Save changes'}
          </Button>
        </DialogFooter>
      </form>
    </Dialog>
  )
}
