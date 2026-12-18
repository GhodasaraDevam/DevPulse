import { format } from 'date-fns'
import {
  AlertCircle,
  ArrowLeft,
  Calendar,
  Clock,
  FolderKanban,
  Pencil,
  RefreshCw,
  Trash2,
} from 'lucide-react'
import { useState } from 'react'
import { Link, useNavigate, useParams } from 'react-router-dom'
import { PageHeader } from '@/components/shared/page-header'
import {
  Badge,
  Button,
  Card,
  CardContent,
  CardDescription,
  CardHeader,
  CardTitle,
  LoadingState,
} from '@/components/ui'
import { buttonVariants } from '@/components/ui/button-variants'
import { ProjectGitHubSection } from '@/features/github/components/project-github-section'
import { EditProjectDialog } from '@/features/projects/components/edit-project-dialog'
import { ProjectStatusBadge } from '@/features/projects/components/project-status-badge'
import { ProjectStatusSelector } from '@/features/projects/components/project-status-selector'
import {
  useDeleteProjectMutation,
  useProjectQuery,
} from '@/features/projects/hooks/use-projects'
import { ConfirmDialog } from '@/features/workspace/components/confirm-dialog'
import { useActiveWorkspace } from '@/features/workspace/hooks/use-active-workspace'
import { normalizeApiError } from '@/lib/api-error'

function formatDateTime(iso: string): string {
  const parsed = new Date(iso)
  if (Number.isNaN(parsed.getTime())) return '—'
  return format(parsed, 'MMM d, yyyy · h:mm a')
}

export function ProjectDetailPage() {
  const { projectId } = useParams<{ projectId: string }>()
  const navigate = useNavigate()
  const {
    workspaceId,
    workspace,
    isLoading: isWorkspaceLoading,
    isError: isWorkspaceError,
    error: workspaceError,
  } = useActiveWorkspace()

  const [isEditOpen, setIsEditOpen] = useState(false)
  const [isDeleteOpen, setIsDeleteOpen] = useState(false)
  const [deleteError, setDeleteError] = useState<string | null>(null)
  const [statusError, setStatusError] = useState<string | null>(null)
  const [prevProjectId, setPrevProjectId] = useState<string | undefined>(projectId)

  if (prevProjectId !== projectId) {
    setPrevProjectId(projectId)
    setStatusError(null)
    setIsEditOpen(false)
    setIsDeleteOpen(false)
    setDeleteError(null)
  }

  const projectQuery = useProjectQuery(workspace ? workspaceId : null, projectId)
  const deleteProject = useDeleteProjectMutation(workspaceId ?? '', projectId ?? '')

  if (isWorkspaceLoading) {
    return <LoadingState label="Loading workspace..." />
  }

  if (isWorkspaceError || !workspace || !workspaceId) {
    return (
      <div className="space-y-6">
        <PageHeader
          title="Project details"
          actions={
            <Link to="/workspaces" className={buttonVariants({ variant: 'secondary', size: 'sm' })}>
              <ArrowLeft className="h-3.5 w-3.5" aria-hidden="true" />
              Back to workspaces
            </Link>
          }
        />
        <Card className="border-rose-200/80">
          <CardContent className="flex flex-col items-center justify-center gap-3 py-12 text-center">
            <AlertCircle className="h-6 w-6 text-rose-600" aria-hidden="true" />
            <div className="space-y-1">
              <h2 className="text-sm font-semibold text-slate-900">Unable to load workspace</h2>
              <p className="max-w-md text-xs text-slate-500">
                {workspaceError?.message ?? 'Workspace is unavailable.'}
              </p>
            </div>
          </CardContent>
        </Card>
      </div>
    )
  }

  const projectsListHref = `/workspaces/${workspaceId}/projects`
  const canManageProject = workspace.role === 'ADMIN' || workspace.role === 'MAINTAINER'

  if (projectQuery.isLoading) {
    return <LoadingState label="Loading project..." />
  }

  if (projectQuery.isError) {
    const normalized = normalizeApiError(projectQuery.error)
    const isNotFound = normalized.status === 404

    return (
      <div className="space-y-6">
        <PageHeader
          title={isNotFound ? 'Project not found' : 'Project details'}
          actions={
            <Link
              to={projectsListHref}
              className={buttonVariants({ variant: 'secondary', size: 'sm' })}
            >
              <ArrowLeft className="h-3.5 w-3.5" aria-hidden="true" />
              Back to projects
            </Link>
          }
        />
        <Card className={isNotFound ? undefined : 'border-rose-200/80'}>
          <CardContent className="flex flex-col items-center justify-center gap-3 py-12 text-center">
            <div
              className={
                isNotFound
                  ? 'flex h-10 w-10 items-center justify-center rounded-lg border border-slate-200 bg-slate-50 text-slate-500'
                  : 'flex h-10 w-10 items-center justify-center rounded-lg border border-rose-200 bg-rose-50 text-rose-600'
              }
            >
              {isNotFound ? (
                <FolderKanban className="h-5 w-5" aria-hidden="true" />
              ) : (
                <AlertCircle className="h-5 w-5" aria-hidden="true" />
              )}
            </div>
            <div className="space-y-1">
              <h2 className="text-sm font-semibold text-slate-900">
                {isNotFound ? 'Project not found' : 'Unable to load project'}
              </h2>
              <p className="max-w-md text-xs text-slate-500">
                {isNotFound
                  ? 'This project does not exist in the active workspace or you no longer have access to it.'
                  : normalized.message}
              </p>
            </div>
            <div className="flex items-center gap-2 pt-1">
              {!isNotFound && (
                <Button
                  variant="secondary"
                  size="sm"
                  onClick={() => void projectQuery.refetch()}
                  isLoading={projectQuery.isFetching}
                  disabled={projectQuery.isFetching}
                >
                  <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
                  Retry
                </Button>
              )}
              <Link
                to={projectsListHref}
                className={buttonVariants({
                  variant: isNotFound ? 'primary' : 'ghost',
                  size: 'sm',
                })}
              >
                Back to projects
              </Link>
            </div>
          </CardContent>
        </Card>
      </div>
    )
  }

  const project = projectQuery.data
  if (!project) {
    return null
  }

  const handleDeleteProject = async () => {
    if (deleteProject.isPending) return
    setDeleteError(null)
    try {
      await deleteProject.mutateAsync()
      setIsDeleteOpen(false)
      navigate(projectsListHref, { replace: true })
    } catch (error) {
      setDeleteError(normalizeApiError(error).message)
    }
  }

  return (
    <div className="space-y-6">
      <div className="space-y-3">
        <Link
          to={projectsListHref}
          className="inline-flex items-center gap-1.5 text-xs font-medium text-slate-500 transition-colors hover:text-slate-900"
        >
          <ArrowLeft className="h-3.5 w-3.5" aria-hidden="true" />
          Back to projects
        </Link>

        <PageHeader
          title={project.name}
          description={`Project in ${workspace.name}`}
          actions={
            <div className="flex flex-wrap items-center gap-2.5">
              {canManageProject ? (
                <ProjectStatusSelector
                  workspaceId={workspaceId}
                  projectId={project.id}
                  currentStatus={project.status}
                  onError={setStatusError}
                />
              ) : (
                <ProjectStatusBadge status={project.status} />
              )}
              {canManageProject && (
                <Button
                  type="button"
                  variant="secondary"
                  size="sm"
                  onClick={() => setIsEditOpen(true)}
                >
                  <Pencil className="h-3.5 w-3.5" aria-hidden="true" />
                  Edit project
                </Button>
              )}
            </div>
          }
        />
      </div>

      {statusError && (
        <div
          role="alert"
          className="flex items-start gap-2 rounded-md border border-rose-200 bg-rose-50 px-3 py-2 text-xs text-rose-700"
        >
          <AlertCircle className="mt-0.5 h-3.5 w-3.5 shrink-0" aria-hidden="true" />
          <span>{statusError}</span>
        </div>
      )}

      <div className="grid grid-cols-1 gap-6 lg:grid-cols-3">
        <Card className="lg:col-span-2">
          <CardHeader>
            <CardTitle className="text-sm">Overview</CardTitle>
          </CardHeader>
          <CardContent className="space-y-4">
            <div className="space-y-1.5">
              <h3 className="text-xs font-medium uppercase tracking-wide text-slate-400">
                Description
              </h3>
              <p className="whitespace-pre-wrap text-sm leading-relaxed text-slate-700">
                {project.description || 'No description provided.'}
              </p>
            </div>
          </CardContent>
        </Card>

        <Card>
          <CardHeader>
            <CardTitle className="text-sm">Details</CardTitle>
          </CardHeader>
          <CardContent className="space-y-4 text-xs">
            <div className="flex items-center justify-between gap-2 border-b border-slate-100 pb-3">
              <span className="text-slate-500">Project key</span>
              <Badge variant="outline" className="font-mono uppercase">
                {project.projectKey}
              </Badge>
            </div>

            <div className="flex items-center justify-between gap-2 border-b border-slate-100 pb-3">
              <span className="text-slate-500">Status</span>
              <ProjectStatusBadge status={project.status} />
            </div>

            <div className="flex items-center justify-between gap-2 border-b border-slate-100 pb-3">
              <span className="flex items-center gap-1.5 text-slate-500">
                <Calendar className="h-3.5 w-3.5 text-slate-400" aria-hidden="true" />
                Created
              </span>
              <span className="font-medium text-slate-700">{formatDateTime(project.createdAt)}</span>
            </div>

            <div className="flex items-center justify-between gap-2">
              <span className="flex items-center gap-1.5 text-slate-500">
                <Clock className="h-3.5 w-3.5 text-slate-400" aria-hidden="true" />
                Last updated
              </span>
              <span className="font-medium text-slate-700">{formatDateTime(project.updatedAt)}</span>
            </div>
          </CardContent>
        </Card>
      </div>

      <ProjectGitHubSection
        workspaceId={workspaceId}
        projectId={project.id}
        canManageProject={canManageProject}
      />

      {canManageProject && (
        <Card className="border-rose-200/80">
          <CardHeader>
            <CardTitle className="text-sm text-rose-700">Danger Zone</CardTitle>
            <CardDescription>
              Permanently delete this project and all associated engineering data.
            </CardDescription>
          </CardHeader>
          <CardContent className="flex flex-col items-start justify-between gap-4 border-t border-rose-100 pt-4 sm:flex-row sm:items-center">
            <div className="space-y-0.5">
              <p className="text-sm font-medium text-slate-900">Delete this project</p>
              <p className="text-xs text-slate-500">
                Removes <span className="font-medium text-slate-700">{project.name}</span> (
                <span className="font-mono uppercase">{project.projectKey}</span>) along with its
                issues, sprints, comments, activity history, attachment metadata, and GitHub links.
                This cannot be undone through the UI.
              </p>
            </div>
            <Button
              type="button"
              variant="danger"
              size="sm"
              className="shrink-0"
              onClick={() => {
                setDeleteError(null)
                setIsDeleteOpen(true)
              }}
            >
              <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
              Delete project
            </Button>
          </CardContent>
        </Card>
      )}

      {canManageProject && (
        <EditProjectDialog
          workspaceId={workspaceId}
          project={project}
          open={isEditOpen}
          onOpenChange={setIsEditOpen}
        />
      )}

      {canManageProject && (
        <ConfirmDialog
          open={isDeleteOpen}
          onOpenChange={(open) => {
            if (!open && !deleteProject.isPending) {
              setIsDeleteOpen(false)
              setDeleteError(null)
            }
          }}
          title="Delete project"
          description={`Permanently delete "${project.name}" (${project.projectKey})? This action cannot be undone through the UI and will permanently remove the project, associated issues, sprints and sprint-issue associations, comments, issue activity history, attachment metadata, and GitHub repository connections and issue references. Attachment objects in MinIO are cleaned up asynchronously by the backend, and historical notifications and analytics records may remain preserved.`}
          confirmLabel="Delete project"
          confirmVariant="danger"
          isPending={deleteProject.isPending}
          errorMessage={deleteError}
          requiredText={project.name}
          requiredTextLabel={`Type "${project.name}" to confirm permanent deletion`}
          onConfirm={handleDeleteProject}
        />
      )}
    </div>
  )
}
