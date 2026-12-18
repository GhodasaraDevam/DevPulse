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
import { useCreateWorkspaceMutation } from '@/features/workspace/hooks/use-workspaces'
import { normalizeApiError } from '@/lib/api-error'

export interface CreateWorkspaceDialogProps {
  open: boolean
  onOpenChange: (open: boolean) => void
}

interface WorkspaceFieldErrors {
  name?: string
  description?: string
}

function validateWorkspaceForm(name: string, description: string): WorkspaceFieldErrors {
  const errors: WorkspaceFieldErrors = {}
  const trimmedName = name.trim()

  if (!trimmedName) {
    errors.name = 'Workspace name is required'
  } else if (trimmedName.length < 2 || trimmedName.length > 150) {
    errors.name = 'Workspace name must be between 2 and 150 characters'
  }

  if (description.length > 2000) {
    errors.description = 'Description must not exceed 2000 characters'
  }

  return errors
}

export function CreateWorkspaceDialog({ open, onOpenChange }: CreateWorkspaceDialogProps) {
  const createWorkspace = useCreateWorkspaceMutation()

  const [name, setName] = useState('')
  const [description, setDescription] = useState('')
  const [fieldErrors, setFieldErrors] = useState<WorkspaceFieldErrors>({})
  const [serverError, setServerError] = useState<string | null>(null)

  const resetForm = () => {
    setName('')
    setDescription('')
    setFieldErrors({})
    setServerError(null)
  }

  const handleClose = () => {
    if (createWorkspace.isPending) return
    resetForm()
    onOpenChange(false)
  }

  const handleSubmit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    if (createWorkspace.isPending) return

    const validationErrors = validateWorkspaceForm(name, description)
    if (Object.keys(validationErrors).length > 0) {
      setFieldErrors(validationErrors)
      setServerError(null)
      return
    }

    setFieldErrors({})
    setServerError(null)

    const trimmedDescription = description.trim()

    try {
      await createWorkspace.mutateAsync({
        name: name.trim(),
        ...(trimmedDescription ? { description: trimmedDescription } : {}),
      })
      resetForm()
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
        <DialogTitle>Create workspace</DialogTitle>
        <DialogDescription>
          Create a shared workspace for your engineering team and projects.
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
            <label htmlFor="workspace-name" className="block text-xs font-medium text-slate-700">
              Workspace name
            </label>
            <Input
              id="workspace-name"
              type="text"
              placeholder="Core Platform"
              value={name}
              onChange={(e) => setName(e.target.value)}
              error={fieldErrors.name}
              disabled={createWorkspace.isPending}
              autoFocus
            />
          </div>

          <div className="space-y-1.5">
            <label
              htmlFor="workspace-description"
              className="block text-xs font-medium text-slate-700"
            >
              Description <span className="font-normal text-slate-400">(optional)</span>
            </label>
            <Textarea
              id="workspace-description"
              placeholder="Briefly describe what this workspace owns..."
              value={description}
              onChange={(e) => setDescription(e.target.value)}
              error={fieldErrors.description}
              disabled={createWorkspace.isPending}
            />
          </div>
        </DialogContent>

        <DialogFooter>
          <Button
            type="button"
            variant="secondary"
            onClick={handleClose}
            disabled={createWorkspace.isPending}
          >
            Cancel
          </Button>
          <Button
            type="submit"
            isLoading={createWorkspace.isPending}
            disabled={createWorkspace.isPending}
          >
            {createWorkspace.isPending ? 'Creating...' : 'Create workspace'}
          </Button>
        </DialogFooter>
      </form>
    </Dialog>
  )
}
