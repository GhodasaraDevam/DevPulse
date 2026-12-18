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
} from '@/components/ui'
import { useAddWorkspaceMemberMutation } from '@/features/workspace/hooks/use-workspaces'
import { normalizeApiError } from '@/lib/api-error'
import type { WorkspaceRole } from '@/types/workspace'

export interface AddMemberDialogProps {
  workspaceId: string
  open: boolean
  onOpenChange: (open: boolean) => void
}

interface AddMemberFieldErrors {
  email?: string
  role?: string
}

const EMAIL_REGEX = /^[^\s@]+@[^\s@]+\.[^\s@]+$/

function validateAddMember(email: string): AddMemberFieldErrors {
  const errors: AddMemberFieldErrors = {}
  const trimmedEmail = email.trim()

  if (!trimmedEmail) {
    errors.email = 'Email is required'
  } else if (!EMAIL_REGEX.test(trimmedEmail)) {
    errors.email = 'Email format is invalid'
  } else if (trimmedEmail.length > 255) {
    errors.email = 'Email must not exceed 255 characters'
  }

  return errors
}

export function AddMemberDialog({ workspaceId, open, onOpenChange }: AddMemberDialogProps) {
  const addMember = useAddWorkspaceMemberMutation(workspaceId)

  const [email, setEmail] = useState('')
  const [role, setRole] = useState<WorkspaceRole>('MEMBER')
  const [fieldErrors, setFieldErrors] = useState<AddMemberFieldErrors>({})
  const [serverError, setServerError] = useState<string | null>(null)

  const resetForm = () => {
    setEmail('')
    setRole('MEMBER')
    setFieldErrors({})
    setServerError(null)
  }

  const handleClose = () => {
    if (addMember.isPending) return
    resetForm()
    onOpenChange(false)
  }

  const handleSubmit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    if (addMember.isPending) return

    const validationErrors = validateAddMember(email)
    if (Object.keys(validationErrors).length > 0) {
      setFieldErrors(validationErrors)
      setServerError(null)
      return
    }

    setFieldErrors({})
    setServerError(null)

    try {
      await addMember.mutateAsync({
        email: email.trim(),
        role,
      })
      resetForm()
      onOpenChange(false)
    } catch (error) {
      const normalized = normalizeApiError(error)
      if (Object.keys(normalized.fieldErrors).length > 0) {
        setFieldErrors({
          email: normalized.fieldErrors.email,
          role: normalized.fieldErrors.role,
        })
      }
      setServerError(normalized.message)
    }
  }

  return (
    <Dialog open={open} onOpenChange={handleClose}>
      <DialogHeader onClose={handleClose}>
        <DialogTitle>Add workspace member</DialogTitle>
        <DialogDescription>
          Add an existing registered DevPulse user to this workspace by email.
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
            <label htmlFor="add-member-email" className="block text-xs font-medium text-slate-700">
              User email
            </label>
            <Input
              id="add-member-email"
              type="email"
              placeholder="teammate@company.com"
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              error={fieldErrors.email}
              disabled={addMember.isPending}
              autoFocus
            />
          </div>

          <div className="space-y-1.5">
            <label htmlFor="add-member-role" className="block text-xs font-medium text-slate-700">
              Role
            </label>
            <select
              id="add-member-role"
              value={role}
              onChange={(e) => setRole(e.target.value as WorkspaceRole)}
              disabled={addMember.isPending}
              className="flex h-9 w-full rounded-md border border-slate-200 bg-white px-3 py-1.5 text-sm text-slate-900 shadow-xs transition-colors focus-visible:border-indigo-500 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-indigo-500/20 disabled:cursor-not-allowed disabled:bg-slate-50 disabled:text-slate-500"
            >
              <option value="MEMBER">MEMBER</option>
              <option value="MAINTAINER">MAINTAINER</option>
              <option value="ADMIN">ADMIN</option>
            </select>
            {fieldErrors.role && <p className="text-xs text-rose-600">{fieldErrors.role}</p>}
          </div>
        </DialogContent>

        <DialogFooter>
          <Button
            type="button"
            variant="secondary"
            onClick={handleClose}
            disabled={addMember.isPending}
          >
            Cancel
          </Button>
          <Button type="submit" isLoading={addMember.isPending} disabled={addMember.isPending}>
            {addMember.isPending ? 'Adding...' : 'Add member'}
          </Button>
        </DialogFooter>
      </form>
    </Dialog>
  )
}
