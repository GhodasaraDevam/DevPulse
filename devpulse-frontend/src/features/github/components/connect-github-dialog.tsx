import { AlertCircle, Info } from 'lucide-react'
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
import { useConnectGitHubMutation } from '@/features/github/hooks/use-github'
import {
  validateConnectGitHubForm,
  type ConnectGitHubFieldErrors,
  type ConnectGitHubFormValues,
} from '@/features/github/lib/github-form-validation'
import { normalizeApiError } from '@/lib/api-error'

export interface ConnectGitHubDialogProps {
  workspaceId: string
  projectId: string
  open: boolean
  onOpenChange: (open: boolean) => void
}

const INITIAL_VALUES: ConnectGitHubFormValues = {
  githubRepositoryId: '',
  ownerLogin: '',
  repositoryName: '',
  htmlUrl: '',
  defaultBranch: '',
  installationId: '',
}

export function ConnectGitHubDialog({
  workspaceId,
  projectId,
  open,
  onOpenChange,
}: ConnectGitHubDialogProps) {
  const connectMutation = useConnectGitHubMutation(workspaceId, projectId)

  const [prevOpen, setPrevOpen] = useState(open)
  const [values, setValues] = useState<ConnectGitHubFormValues>(INITIAL_VALUES)
  const [fieldErrors, setFieldErrors] = useState<ConnectGitHubFieldErrors>({})
  const [serverError, setServerError] = useState<string | null>(null)

  if (prevOpen !== open) {
    setPrevOpen(open)
    if (open) {
      setValues(INITIAL_VALUES)
      setFieldErrors({})
      setServerError(null)
    }
  }

  const handleClose = () => {
    if (connectMutation.isPending) return
    onOpenChange(false)
  }

  const updateField = (field: keyof ConnectGitHubFormValues, value: string) => {
    setValues((prev) => ({ ...prev, [field]: value }))
  }

  const handleSubmit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    if (connectMutation.isPending) return

    const { errors, payload } = validateConnectGitHubForm(values)
    if (Object.keys(errors).length > 0 || !payload) {
      setFieldErrors(errors)
      setServerError(null)
      return
    }

    setFieldErrors({})
    setServerError(null)

    try {
      await connectMutation.mutateAsync(payload)
      onOpenChange(false)
    } catch (error) {
      const normalized = normalizeApiError(error)
      if (Object.keys(normalized.fieldErrors).length > 0) {
        setFieldErrors({
          githubRepositoryId: normalized.fieldErrors.githubRepositoryId,
          ownerLogin: normalized.fieldErrors.ownerLogin,
          repositoryName: normalized.fieldErrors.repositoryName,
          htmlUrl: normalized.fieldErrors.htmlUrl,
          defaultBranch: normalized.fieldErrors.defaultBranch,
          installationId: normalized.fieldErrors.installationId,
        })
      }
      setServerError(normalized.message)
    }
  }

  return (
    <Dialog open={open} onOpenChange={handleClose}>
      <DialogHeader onClose={handleClose}>
        <DialogTitle>Connect GitHub repository</DialogTitle>
        <DialogDescription>
          Enter the repository metadata manually to link it with this project.
        </DialogDescription>
      </DialogHeader>

      <form onSubmit={handleSubmit} noValidate>
        <DialogContent className="max-h-[calc(100vh-12rem)] space-y-4 overflow-y-auto">
          <div className="flex items-start gap-2 rounded-md border border-slate-200 bg-slate-50 px-3 py-2 text-xs text-slate-600">
            <Info className="mt-0.5 h-3.5 w-3.5 shrink-0 text-slate-500" aria-hidden="true" />
            <span>
              Repository details are entered manually. DevPulse currently stores the supplied
              metadata and does not verify repository existence, ownership, or access through
              GitHub.
            </span>
          </div>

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
              htmlFor="connect-github-repo-id"
              className="block text-xs font-medium text-slate-700"
            >
              GitHub repository ID
            </label>
            <Input
              id="connect-github-repo-id"
              type="text"
              inputMode="numeric"
              placeholder="123456789"
              value={values.githubRepositoryId}
              onChange={(e) => updateField('githubRepositoryId', e.target.value)}
              error={fieldErrors.githubRepositoryId}
              disabled={connectMutation.isPending}
              autoFocus
            />
          </div>

          <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
            <div className="space-y-1.5">
              <label
                htmlFor="connect-github-owner"
                className="block text-xs font-medium text-slate-700"
              >
                Owner login
              </label>
              <Input
                id="connect-github-owner"
                type="text"
                placeholder="devpulse-org"
                value={values.ownerLogin}
                onChange={(e) => updateField('ownerLogin', e.target.value)}
                error={fieldErrors.ownerLogin}
                disabled={connectMutation.isPending}
              />
            </div>

            <div className="space-y-1.5">
              <label
                htmlFor="connect-github-repo-name"
                className="block text-xs font-medium text-slate-700"
              >
                Repository name
              </label>
              <Input
                id="connect-github-repo-name"
                type="text"
                placeholder="core-api"
                value={values.repositoryName}
                onChange={(e) => updateField('repositoryName', e.target.value)}
                error={fieldErrors.repositoryName}
                disabled={connectMutation.isPending}
              />
            </div>
          </div>

          <div className="space-y-1.5">
            <label
              htmlFor="connect-github-html-url"
              className="block text-xs font-medium text-slate-700"
            >
              Repository URL
            </label>
            <Input
              id="connect-github-html-url"
              type="url"
              placeholder="https://github.com/devpulse-org/core-api"
              value={values.htmlUrl}
              onChange={(e) => updateField('htmlUrl', e.target.value)}
              error={fieldErrors.htmlUrl}
              disabled={connectMutation.isPending}
            />
          </div>

          <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
            <div className="space-y-1.5">
              <label
                htmlFor="connect-github-default-branch"
                className="block text-xs font-medium text-slate-700"
              >
                Default branch <span className="font-normal text-slate-400">(optional)</span>
              </label>
              <Input
                id="connect-github-default-branch"
                type="text"
                placeholder="main"
                value={values.defaultBranch}
                onChange={(e) => updateField('defaultBranch', e.target.value)}
                error={fieldErrors.defaultBranch}
                disabled={connectMutation.isPending}
              />
            </div>

            <div className="space-y-1.5">
              <label
                htmlFor="connect-github-installation-id"
                className="block text-xs font-medium text-slate-700"
              >
                Installation ID <span className="font-normal text-slate-400">(optional)</span>
              </label>
              <Input
                id="connect-github-installation-id"
                type="text"
                inputMode="numeric"
                placeholder="987654"
                value={values.installationId}
                onChange={(e) => updateField('installationId', e.target.value)}
                error={fieldErrors.installationId}
                disabled={connectMutation.isPending}
              />
            </div>
          </div>
        </DialogContent>

        <DialogFooter>
          <Button
            type="button"
            variant="secondary"
            onClick={handleClose}
            disabled={connectMutation.isPending}
          >
            Cancel
          </Button>
          <Button
            type="submit"
            isLoading={connectMutation.isPending}
            disabled={connectMutation.isPending}
          >
            {connectMutation.isPending ? 'Connecting...' : 'Connect repository'}
          </Button>
        </DialogFooter>
      </form>
    </Dialog>
  )
}
