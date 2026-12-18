import { format } from 'date-fns'
import {
  AlertCircle,
  ArrowLeft,
  Calendar,
  ChevronLeft,
  ChevronRight,
  FolderKanban,
  Plus,
  RefreshCw,
} from 'lucide-react'
import { useState } from 'react'
import { Link } from 'react-router-dom'
import { PageHeader } from '@/components/shared/page-header'
import {
  Button,
  Card,
  CardContent,
  CardDescription,
  CardFooter,
  CardHeader,
  CardTitle,
  EmptyState,
  LoadingState,
} from '@/components/ui'
import { buttonVariants } from '@/components/ui/button-variants'
import { CreateProjectDialog } from '@/features/projects/components/create-project-dialog'
import { ProjectStatusBadge } from '@/features/projects/components/project-status-badge'
import { useProjectsQuery } from '@/features/projects/hooks/use-projects'
import { useActiveWorkspace } from '@/features/workspace/hooks/use-active-workspace'
import { normalizeApiError } from '@/lib/api-error'

const PAGE_SIZE = 20
const DEFAULT_SORT = 'createdAt,DESC'

function formatIsoDate(iso: string): string {
  const parsed = new Date(iso)
  if (Number.isNaN(parsed.getTime())) return '—'
  return format(parsed, 'MMM d, yyyy')
}

export function ProjectsPage() {
  const {
    workspaceId,
    workspace,
    isLoading: isWorkspaceLoading,
    isError: isWorkspaceError,
    error: workspaceError,
  } = useActiveWorkspace()

  const [page, setPage] = useState(0)
  const [prevWorkspaceId, setPrevWorkspaceId] = useState<string | null>(workspaceId)
  const [isCreateOpen, setIsCreateOpen] = useState(false)

  if (prevWorkspaceId !== workspaceId) {
    setPrevWorkspaceId(workspaceId)
    setPage(0)
  }

  const projectsQuery = useProjectsQuery(workspace ? workspaceId : null, {
    page,
    size: PAGE_SIZE,
    sort: DEFAULT_SORT,
  })

  if (isWorkspaceLoading) {
    return <LoadingState label="Loading workspace..." />
  }

  if (isWorkspaceError || !workspace || !workspaceId) {
    return (
      <div className="space-y-6">
        <PageHeader
          title="Projects"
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

  const canCreateProject = workspace.role === 'ADMIN' || workspace.role === 'MAINTAINER'
  const projectsErrorMessage = projectsQuery.isError
    ? normalizeApiError(projectsQuery.error).message
    : null
  const pageData = projectsQuery.data

  return (
    <div className="space-y-6">
      <PageHeader
        title="Projects"
        description={`Organize repositories, Kanban boards, and engineering initiatives in ${workspace.name}.`}
        actions={
          canCreateProject ? (
            <Button onClick={() => setIsCreateOpen(true)}>
              <Plus className="h-4 w-4" aria-hidden="true" />
              New project
            </Button>
          ) : undefined
        }
      />

      {projectsQuery.isLoading ? (
        <LoadingState label="Loading projects..." />
      ) : projectsQuery.isError ? (
        <Card className="border-rose-200/80">
          <CardContent className="flex flex-col items-center justify-center gap-3 py-10 text-center">
            <div className="flex h-10 w-10 items-center justify-center rounded-lg border border-rose-200 bg-rose-50 text-rose-600">
              <AlertCircle className="h-5 w-5" aria-hidden="true" />
            </div>
            <div className="space-y-1">
              <h2 className="text-sm font-semibold text-slate-900">Unable to load projects</h2>
              <p className="max-w-md text-xs text-slate-500">{projectsErrorMessage}</p>
            </div>
            <Button
              variant="secondary"
              size="sm"
              onClick={() => void projectsQuery.refetch()}
              isLoading={projectsQuery.isFetching}
              disabled={projectsQuery.isFetching}
            >
              <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
              Retry
            </Button>
          </CardContent>
        </Card>
      ) : !pageData || pageData.content.length === 0 ? (
        <EmptyState
          icon={FolderKanban}
          title="No projects yet"
          description={
            canCreateProject
              ? 'Create your first project to organize issues, sprints, and repositories.'
              : 'No projects have been created in this workspace yet.'
          }
          action={
            canCreateProject ? (
              <Button onClick={() => setIsCreateOpen(true)}>
                <Plus className="h-4 w-4" aria-hidden="true" />
                New project
              </Button>
            ) : undefined
          }
        />
      ) : (
        <div className="space-y-5">
          <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-3">
            {pageData.content.map((project) => (
              <Link
                key={project.id}
                to={`/workspaces/${workspaceId}/projects/${project.id}`}
                className="group block rounded-xl focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-indigo-500"
              >
                <Card className="flex h-full flex-col transition-colors group-hover:border-slate-300 group-hover:shadow-sm">
                  <CardHeader className="pb-3">
                    <div className="flex items-start justify-between gap-2">
                      <CardTitle className="truncate text-sm transition-colors group-hover:text-indigo-600">
                        {project.name}
                      </CardTitle>
                      <ProjectStatusBadge status={project.status} className="shrink-0" />
                    </div>
                    <CardDescription className="font-mono text-[11px] uppercase">
                      {project.projectKey}
                    </CardDescription>
                  </CardHeader>
                  <CardContent className="flex-1 pb-4">
                    <p className="line-clamp-2 text-xs leading-relaxed text-slate-600">
                      {project.description || 'No description provided.'}
                    </p>
                  </CardContent>
                  <CardFooter className="justify-between text-xs text-slate-400">
                    <span className="flex items-center gap-1.5">
                      <Calendar className="h-3.5 w-3.5" aria-hidden="true" />
                      Created {formatIsoDate(project.createdAt)}
                    </span>
                  </CardFooter>
                </Card>
              </Link>
            ))}
          </div>

          {pageData.totalPages > 1 && (
            <div className="flex items-center justify-between border-t border-slate-200/80 pt-4">
              <p className="text-xs text-slate-500">
                Page {pageData.page + 1} of {pageData.totalPages} ({pageData.totalElements}{' '}
                {pageData.totalElements === 1 ? 'project' : 'projects'})
              </p>
              <div className="flex items-center gap-2">
                <Button
                  type="button"
                  variant="secondary"
                  size="sm"
                  disabled={pageData.first || projectsQuery.isFetching}
                  onClick={() => setPage((prev) => Math.max(0, prev - 1))}
                >
                  <ChevronLeft className="h-3.5 w-3.5" aria-hidden="true" />
                  Previous
                </Button>
                <Button
                  type="button"
                  variant="secondary"
                  size="sm"
                  disabled={pageData.last || projectsQuery.isFetching}
                  onClick={() => setPage((prev) => prev + 1)}
                >
                  Next
                  <ChevronRight className="h-3.5 w-3.5" aria-hidden="true" />
                </Button>
              </div>
            </div>
          )}
        </div>
      )}

      {canCreateProject && (
        <CreateProjectDialog
          workspaceId={workspaceId}
          open={isCreateOpen}
          onOpenChange={setIsCreateOpen}
        />
      )}
    </div>
  )
}
