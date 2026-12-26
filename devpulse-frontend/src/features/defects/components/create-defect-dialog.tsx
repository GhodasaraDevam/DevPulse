import { useState, type FormEvent } from 'react'
import { AlertCircle } from 'lucide-react'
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
import { useCreateDefectMutation } from '../hooks/use-defects'
import { normalizeApiError } from '@/lib/api-error'
import type { DefectEnvironment, DefectPriority, DefectSeverity } from '@/types/defect'
import type { ProjectResponse } from '@/types/project'

interface CreateDefectDialogProps {
  open: boolean
  onClose: () => void
  workspaceId: string
  projects: ProjectResponse[]
  defaultProjectId?: string
  onCreated?: (defectId: string) => void
}

const SEVERITIES: DefectSeverity[] = ['BLOCKER', 'CRITICAL', 'MAJOR', 'MINOR', 'TRIVIAL']
const PRIORITIES: DefectPriority[] = ['CRITICAL', 'HIGH', 'MEDIUM', 'LOW']
const ENVIRONMENTS: DefectEnvironment[] = ['DEV', 'QA', 'STAGING', 'UAT', 'PROD']

export function CreateDefectDialog({
  open,
  onClose,
  workspaceId,
  projects,
  defaultProjectId,
  onCreated,
}: CreateDefectDialogProps) {
  const createMutation = useCreateDefectMutation(workspaceId)
  const [projectId, setProjectId] = useState(defaultProjectId || projects[0]?.id || '')
  const [title, setTitle] = useState('')
  const [moduleName, setModuleName] = useState('')
  const [environment, setEnvironment] = useState<DefectEnvironment | ''>('QA')
  const [environmentDetails, setEnvironmentDetails] = useState('')
  const [foundInBuild, setFoundInBuild] = useState('')
  const [severity, setSeverity] = useState<DefectSeverity>('MAJOR')
  const [priority, setPriority] = useState<DefectPriority>('MEDIUM')
  const [stepsToReproduce, setStepsToReproduce] = useState('')
  const [expectedResult, setExpectedResult] = useState('')
  const [actualResult, setActualResult] = useState('')
  const [description, setDescription] = useState('')
  const [linkedIssueId, setLinkedIssueId] = useState('')
  const [dueDate, setDueDate] = useState('')
  const [errorMsg, setErrorMsg] = useState<string | null>(null)

  const handleClose = () => {
    setErrorMsg(null)
    onClose()
  }

  const handleSubmit = async (e: FormEvent) => {
    e.preventDefault()
    setErrorMsg(null)
    const targetProject = projectId || projects[0]?.id
    if (!targetProject) {
      setErrorMsg('Please select a project.')
      return
    }
    try {
      const created = await createMutation.mutateAsync({
        projectId: targetProject,
        payload: {
          title: title.trim(),
          description: description.trim() || undefined,
          module: moduleName.trim() || undefined,
          environment: environment || undefined,
          environmentDetails: environmentDetails.trim() || undefined,
          foundInBuild: foundInBuild.trim(),
          stepsToReproduce: stepsToReproduce.trim(),
          expectedResult: expectedResult.trim(),
          actualResult: actualResult.trim(),
          severity,
          priority,
          linkedIssueId: linkedIssueId.trim() || undefined,
          dueDate: dueDate || undefined,
        },
      })
      setTitle('')
      setFoundInBuild('')
      setStepsToReproduce('')
      setExpectedResult('')
      setActualResult('')
      setDescription('')
      setModuleName('')
      setEnvironmentDetails('')
      setLinkedIssueId('')
      setDueDate('')
      onClose()
      onCreated?.(created.id)
    } catch (err) {
      setErrorMsg(normalizeApiError(err).message)
    }
  }

  const suggestedPriority =
    severity === 'BLOCKER' || severity === 'CRITICAL' ? 'CRITICAL or HIGH' : null

  return (
    <Dialog open={open} onOpenChange={(next) => { if (!next) handleClose() }}>
      <DialogHeader>
        <DialogTitle>Report QA Defect</DialogTitle>
        <DialogDescription>
          Record reproduction details, environment, build, technical severity, and business priority.
        </DialogDescription>
      </DialogHeader>
      <form onSubmit={handleSubmit}>
        <DialogContent className="max-h-[70vh] space-y-4 overflow-y-auto">
          {errorMsg && (
            <div role="alert" className="flex items-start gap-2 rounded-md border border-rose-200 bg-rose-50 p-3 text-xs text-rose-700">
              <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
              <span>{errorMsg}</span>
            </div>
          )}

          <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
            <div>
              <label htmlFor="defect-project" className="mb-1 block text-xs font-medium text-slate-700">
                Project *
              </label>
              <select
                id="defect-project"
                required
                value={projectId || projects[0]?.id || ''}
                onChange={(e) => setProjectId(e.target.value)}
                className="h-9 w-full rounded-md border border-slate-200 bg-white px-2.5 text-sm text-slate-900"
              >
                {projects.map((p) => (
                  <option key={p.id} value={p.id}>
                    {p.projectKey} — {p.name}
                  </option>
                ))}
              </select>
            </div>
            <div>
              <label htmlFor="defect-build" className="mb-1 block text-xs font-medium text-slate-700">
                Found in build *
              </label>
              <Input
                id="defect-build"
                required
                value={foundInBuild}
                onChange={(e) => setFoundInBuild(e.target.value)}
                placeholder="e.g. 2.4.1-rc3"
              />
            </div>
          </div>

          <div>
            <label htmlFor="defect-title" className="mb-1 block text-xs font-medium text-slate-700">
              Title *
            </label>
            <Input
              id="defect-title"
              required
              minLength={3}
              maxLength={250}
              value={title}
              onChange={(e) => setTitle(e.target.value)}
              placeholder="Concise summary of the defect"
            />
          </div>

          <div className="grid grid-cols-1 gap-3 sm:grid-cols-3">
            <div>
              <label htmlFor="defect-severity" className="mb-1 block text-xs font-medium text-slate-700">
                Severity *
              </label>
              <select
                id="defect-severity"
                value={severity}
                onChange={(e) => setSeverity(e.target.value as DefectSeverity)}
                className="h-9 w-full rounded-md border border-slate-200 bg-white px-2.5 text-sm text-slate-900"
              >
                {SEVERITIES.map((s) => (
                  <option key={s} value={s}>{s}</option>
                ))}
              </select>
            </div>
            <div>
              <label htmlFor="defect-priority" className="mb-1 block text-xs font-medium text-slate-700">
                Priority *
              </label>
              <select
                id="defect-priority"
                value={priority}
                onChange={(e) => setPriority(e.target.value as DefectPriority)}
                className="h-9 w-full rounded-md border border-slate-200 bg-white px-2.5 text-sm text-slate-900"
              >
                {PRIORITIES.map((p) => (
                  <option key={p} value={p}>{p}</option>
                ))}
              </select>
              {suggestedPriority && priority !== 'CRITICAL' && priority !== 'HIGH' && (
                <p className="mt-1 text-[11px] text-amber-700">
                  Suggestion: consider {suggestedPriority} (priority is not changed automatically).
                </p>
              )}
            </div>
            <div>
              <label htmlFor="defect-env" className="mb-1 block text-xs font-medium text-slate-700">
                Environment
              </label>
              <select
                id="defect-env"
                value={environment}
                onChange={(e) => setEnvironment(e.target.value as DefectEnvironment | '')}
                className="h-9 w-full rounded-md border border-slate-200 bg-white px-2.5 text-sm text-slate-900"
              >
                <option value="">Unspecified</option>
                {ENVIRONMENTS.map((env) => (
                  <option key={env} value={env}>{env}</option>
                ))}
              </select>
            </div>
          </div>

          <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
            <div>
              <label htmlFor="defect-module" className="mb-1 block text-xs font-medium text-slate-700">
                Module / Component
              </label>
              <Input
                id="defect-module"
                value={moduleName}
                onChange={(e) => setModuleName(e.target.value)}
                placeholder="e.g. Auth, Billing, Kanban"
              />
            </div>
            <div>
              <label htmlFor="defect-env-details" className="mb-1 block text-xs font-medium text-slate-700">
                Environment details
              </label>
              <Input
                id="defect-env-details"
                value={environmentDetails}
                onChange={(e) => setEnvironmentDetails(e.target.value)}
                placeholder="e.g. Chrome 131 / macOS"
              />
            </div>
          </div>

          <div>
            <label htmlFor="defect-steps" className="mb-1 block text-xs font-medium text-slate-700">
              Steps to reproduce *
            </label>
            <Textarea
              id="defect-steps"
              required
              rows={3}
              value={stepsToReproduce}
              onChange={(e) => setStepsToReproduce(e.target.value)}
              placeholder="1. Navigate to...&#10;2. Click...&#10;3. Observe..."
            />
          </div>

          <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
            <div>
              <label htmlFor="defect-expected" className="mb-1 block text-xs font-medium text-slate-700">
                Expected result *
              </label>
              <Textarea
                id="defect-expected"
                required
                rows={2}
                value={expectedResult}
                onChange={(e) => setExpectedResult(e.target.value)}
              />
            </div>
            <div>
              <label htmlFor="defect-actual" className="mb-1 block text-xs font-medium text-slate-700">
                Actual result *
              </label>
              <Textarea
                id="defect-actual"
                required
                rows={2}
                value={actualResult}
                onChange={(e) => setActualResult(e.target.value)}
              />
            </div>
          </div>

          <div>
            <label htmlFor="defect-description" className="mb-1 block text-xs font-medium text-slate-700">
              Additional notes (optional)
            </label>
            <Textarea
              id="defect-description"
              rows={2}
              value={description}
              onChange={(e) => setDescription(e.target.value)}
            />
          </div>

          <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
            <div>
              <label htmlFor="defect-linked-issue" className="mb-1 block text-xs font-medium text-slate-700">
                Linked Issue ID (optional)
              </label>
              <Input
                id="defect-linked-issue"
                value={linkedIssueId}
                onChange={(e) => setLinkedIssueId(e.target.value)}
                placeholder="UUID of related DevPulse issue"
              />
            </div>
            <div>
              <label htmlFor="defect-due" className="mb-1 block text-xs font-medium text-slate-700">
                Target due date (optional)
              </label>
              <Input
                id="defect-due"
                type="date"
                value={dueDate}
                onChange={(e) => setDueDate(e.target.value)}
              />
            </div>
          </div>
        </DialogContent>
        <DialogFooter>
          <Button type="button" variant="outline" onClick={handleClose}>
            Cancel
          </Button>
          <Button type="submit" isLoading={createMutation.isPending}>
            Report Defect
          </Button>
        </DialogFooter>
      </form>
    </Dialog>
  )
}
