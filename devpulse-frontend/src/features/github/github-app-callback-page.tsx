import { AlertCircle, CheckCircle2, Info } from 'lucide-react'
import { useEffect, useRef, useState } from 'react'
import { Link, useSearchParams } from 'react-router-dom'
import { Button, Card, CardContent, CardDescription, CardHeader, CardTitle, LoadingState } from '@/components/ui'
import { useSubmitGitHubAppCallbackMutation } from '@/features/github/hooks/use-github'
import { normalizeApiError } from '@/lib/api-error'
import type { GitHubAppCallbackResponse } from '@/types/github'

export function GitHubAppCallbackPage() {
  const [searchParams] = useSearchParams()
  const callbackMutation = useSubmitGitHubAppCallbackMutation()
  const submittedRef = useRef(false)

  const stateParam = searchParams.get('state')?.trim() ?? ''
  const setupAction = searchParams.get('setup_action')?.trim() || 'install'
  const rawInstallationId = searchParams.get('installation_id')?.trim() ?? ''
  const parsedInstallationId = rawInstallationId ? Number(rawInstallationId) : null

  const validationError = !stateParam
    ? 'Missing GitHub App state parameter.'
    : setupAction.toLowerCase() !== 'cancel' &&
        (parsedInstallationId === null || !Number.isInteger(parsedInstallationId) || parsedInstallationId <= 0)
      ? 'Missing or invalid GitHub installation ID.'
      : null

  const [result, setResult] = useState<GitHubAppCallbackResponse | null>(null)
  const [submitError, setSubmitError] = useState<string | null>(null)

  useEffect(() => {
    if (validationError || submittedRef.current) {
      return
    }
    submittedRef.current = true

    void callbackMutation
      .mutateAsync({
        state: stateParam,
        installationId: parsedInstallationId,
        setupAction,
      })
      .then((res) => {
        setResult(res)
      })
      .catch((err) => {
        setSubmitError(normalizeApiError(err).message)
      })
  }, [callbackMutation, parsedInstallationId, setupAction, stateParam, validationError])

  const effectiveError = validationError ?? submitError
  const isCancelled = result?.setupAction?.toLowerCase() === 'cancel'
  const projectHref = result
    ? `/workspaces/${encodeURIComponent(result.workspaceId)}/projects/${encodeURIComponent(result.projectId)}`
    : '/workspaces'

  return (
    <div className="mx-auto max-w-lg py-8">
      <Card>
        <CardHeader>
          <CardTitle>GitHub App Setup</CardTitle>
          <CardDescription>
            Completing your GitHub App installation authorization for DevPulse.
          </CardDescription>
        </CardHeader>
        <CardContent className="space-y-4">
          {!effectiveError && !result ? (
            <LoadingState label="Verifying GitHub App installation..." className="py-6" />
          ) : effectiveError ? (
            <div
              role="alert"
              className="flex items-start gap-2.5 rounded-md border border-rose-200 bg-rose-50 p-4 text-xs text-rose-700"
            >
              <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-rose-600" aria-hidden="true" />
              <div className="space-y-1">
                <p className="font-semibold text-rose-900">GitHub App authorization failed</p>
                <p>{effectiveError}</p>
              </div>
            </div>
          ) : isCancelled ? (
            <div
              role="status"
              className="flex items-start gap-2.5 rounded-md border border-slate-200 bg-slate-50 p-4 text-xs text-slate-700"
            >
              <Info className="mt-0.5 h-4 w-4 shrink-0 text-slate-500" aria-hidden="true" />
              <div className="space-y-1">
                <p className="font-semibold text-slate-900">GitHub App setup cancelled</p>
                <p>No installation changes were saved. You can retry setup from the project page.</p>
              </div>
            </div>
          ) : (
            <div
              role="status"
              className="flex items-start gap-2.5 rounded-md border border-emerald-200 bg-emerald-50 p-4 text-xs text-emerald-800"
            >
              <CheckCircle2 className="mt-0.5 h-4 w-4 shrink-0 text-emerald-600" aria-hidden="true" />
              <div className="space-y-1">
                <p className="font-semibold text-emerald-900">GitHub App connected</p>
                <p>
                  Installation for <span className="font-semibold">{result?.accountLogin}</span> is
                  now authorized. Return to your project to select and connect a repository.
                </p>
              </div>
            </div>
          )}

          <div className="flex justify-end">
            <Link to={projectHref}>
              <Button type="button" variant="secondary" size="sm">
                {result ? 'Return to project' : 'Back to workspaces'}
              </Button>
            </Link>
          </div>
        </CardContent>
      </Card>
    </div>
  )
}
