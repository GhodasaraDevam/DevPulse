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
import { useCreateProjectMutation } from '@/features/projects/hooks/use-projects'
import { normalizeApiError } from '@/lib/api-error'

export interface CreateProjectDialogProps {
  workspaceId: string
  open: boolean
  onOpenChange: (open: boolean) => void
}

interface ProjectFieldErrors {
  name?: string
  projectKey?: string
  description?: string
}

const PROJECT_KEY_REGEX = /^[A-Za-z0-9-]+$/

function validateProjectForm(
  name: string,
  projectKey: string,
  description: string,
): ProjectFieldErrors {
  const errors: ProjectFieldErrors = {}
  const trimmedName = name.trim()
  const trimmedKey = projectKey.trim()

  if (!trimmedName) {
    errors.name = 'Project name is required'
  } else if (trimmedName.length < 2 || trimmedName.length > 150) {
    errors.name = 'Project name must be between 2 and 150 characters'
  }

  if (!trimmedKey) {
    errors.projectKey = 'Project key is required'
  } else if (trimmedKey.length < 2 || trimmedKey.length > 20) {
    errors.projectKey = 'Project key must be between 2 and 20 characters'
  } else if (!PROJECT_KEY_REGEX.test(trimmedKey)) {
    errors.projectKey = 'Project key may only contain letters, numbers, and hyphens'
  }

  if (description.length > 4000) {
    errors.description = 'Description must not exceed 4000 characters'
  }

  return errors
}

export function CreateProjectDialog({
  workspaceId,
  open,
  onOpenChange,
}: CreateProjectDialogProps) {
  const createProject = useCreateProjectMutation(workspaceId)

  const [name, setName] = useState('')
  const [projectKey, setProjectKey] = useState('')
  const [description, setDescription] = useState('')
  const [fieldErrors, setFieldErrors] = useState<ProjectFieldErrors>({})
  const [serverError, setServerError] = useState<string | null>(null)

  const resetForm = () => {
    setName('')
    setProjectKey('')
    setDescription('')
    setFieldErrors({})
    setServerError(null)
  }

  const handleClose = () => {
    if (createProject.isPending) return
    resetForm()
    onOpenChange(false)
  }

  const handleSubmit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    if (createProject.isPending) return

    const validationErrors = validateProjectForm(name, projectKey, description)
    if (Object.keys(validationErrors).length > 0) {
      setFieldErrors(validationErrors)
      setServerError(null)
      return
    }

    setFieldErrors({})
    setServerError(null)

    const trimmedDescription = description.trim()

    try {
      await createProject.mutateAsync({
        name: name.trim(),
        projectKey: projectKey.trim(),
        ...(trimmedDescription ? { description: trimmedDescription } : {}),
      })
      resetForm()
      onOpenChange(false)
    } catch (error) {
      const normalized = normalizeApiError(error)
      if (Object.keys(normalized.fieldErrors).length > 0) {
        setFieldErrors({
          name: normalized.fieldErrors.name,
          projectKey: normalized.fieldErrors.projectKey,
          description: normalized.fieldErrors.description,
        })
      } else if (normalized.status === 409) {
        setFieldErrors({
          projectKey: normalized.message,
        })
      }
      setServerError(normalized.message)
    }
  }

  return (
    <Dialog open={open} onOpenChange={handleClose}>
      <DialogHeader onClose={handleClose}>
        <DialogTitle>Create project</DialogTitle>
        <DialogDescription>
          Create a new project in this workspace. New projects start in PLANNED status.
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
            <label htmlFor="project-name" className="block text-xs font-medium text-slate-700">
              Project name
            </label>
            <Input
              id="project-name"
              type="text"
              placeholder="Authentication Service"
              value={name}
              onChange={(e) => setName(e.target.value)}
              error={fieldErrors.name}
              disabled={createProject.isPending}
              autoFocus
            />
          </div>

          <div className="space-y-1.5">
            <label htmlFor="project-key" className="block text-xs font-medium text-slate-700">
              Project key
            </label>
            <Input
              id="project-key"
              type="text"
              placeholder="AUTH"
              value={projectKey}
              onChange={(e) => setProjectKey(e.target.value)}
              error={fieldErrors.projectKey}
              disabled={createProject.isPending}
              className="font-mono uppercase"
            />
            <p className="text-[11px] text-slate-400">
              2–20 characters: letters, numbers, and hyphens. Normalized to uppercase.
            </p>
          </div>

          <div className="space-y-1.5">
            <label
              htmlFor="project-description"
              className="block text-xs font-medium text-slate-700"
            >
              Description <span className="font-normal text-slate-400">(optional)</span>
            </label>
            <Textarea
              id="project-description"
              placeholder="Briefly describe the scope of this project..."
              value={description}
              onChange={(e) => setDescription(e.target.value)}
              error={fieldErrors.description}
              disabled={createProject.isPending}
            />
          </div>
        </DialogContent>

        <DialogFooter>
          <Button
            type="button"
            variant="secondary"
            onClick={handleClose}
            disabled={createProject.isPending}
          >
            Cancel
          </Button>
          <Button
            type="submit"
            isLoading={createProject.isPending}
            disabled={createProject.isPending}
          >
            {createProject.isPending ? 'Creating...' : 'Create project'}
          </Button>
        </DialogFooter>
      </form>
    </Dialog>
  )
}
