import { format } from 'date-fns'
import {
  AlertCircle,
  ArrowLeft,
  Calendar,
  CheckCircle2,
  ChevronDown,
  ChevronUp,
  FolderKanban,
  Layers,
  ListTodo,
  Pencil,
  Play,
  Plus,
  RefreshCw,
  Trash2,
  X,
} from 'lucide-react'
import { useMemo, useState } from 'react'
import { Link } from 'react-router-dom'
import { PageHeader } from '@/components/shared/page-header'
import {
  Button,
  Card,
  CardContent,
  EmptyState,
  LoadingState,
} from '@/components/ui'
import { buttonVariants } from '@/components/ui/button-variants'
import { buildMemberNameMap } from '@/features/issues/lib/issue-list-helpers'
import { useProjectsQuery } from '@/features/projects/hooks/use-projects'
import { CreateSprintDialog } from '@/features/sprints/components/create-sprint-dialog'
import { EditSprintDialog } from '@/features/sprints/components/edit-sprint-dialog'
import { SprintIssuesSection } from '@/features/sprints/components/sprint-issues-section'
import { SprintStatusBadge } from '@/features/sprints/components/sprint-status-badge'
import {
  useCompleteSprintMutation,
  useDeleteSprintMutation,
  useSprintsQuery,
  useStartSprintMutation,
} from '@/features/sprints/hooks/use-sprints'
import {
  formatSprintErrorMessage,
  getAvailableSprintActions,
  getSprintStatusLabel,
} from '@/features/sprints/lib/sprint-helpers'
import { ConfirmDialog } from '@/features/workspace/components/confirm-dialog'
import { useActiveWorkspace } from '@/features/workspace/hooks/use-active-workspace'
import { useWorkspaceMembersQuery } from '@/features/workspace/hooks/use-workspaces'
import { normalizeApiError } from '@/lib/api-error'
import type { SprintResponse, SprintStatus } from '@/types/sprint'

const SPRINT_STATUS_FILTERS: Array<{ value: '' | SprintStatus; label: string }> = [
  { value: '', label: 'All' },
  { value: 'PLANNED', label: 'Planned' },
  { value: 'ACTIVE', label: 'Active' },
  { value: 'COMPLETED', label: 'Completed' },
]

function formatCalendarDate(value: string): string {
  const parts = value.split('-')
  if (parts.length !== 3) return value
  const year = Number(parts[0])
  const month = Number(parts[1])
  const day = Number(parts[2])
  const parsed = new Date(year, month - 1, day)
  if (Number.isNaN(parsed.getTime())) return value
  return format(parsed, 'MMM d, yyyy')
}

export function SprintsPage() {
  const {
    workspaceId,
    workspace,
    isLoading: isWorkspaceLoading,
    isError: isWorkspaceError,
    error: workspaceError,
  } = useActiveWorkspace()

  const activeWorkspaceId = workspace?.id ?? workspaceId
  const projectsQuery = useProjectsQuery(activeWorkspaceId, {
    page: 0,
    size: 100,
    sort: 'name,ASC',
  })
  const membersQuery = useWorkspaceMembersQuery(
    activeWorkspaceId ?? undefined,
    Boolean(activeWorkspaceId),
  )
  const memberNames = useMemo(() => buildMemberNameMap(membersQuery.data), [membersQuery.data])

  const projects = useMemo(() => projectsQuery.data?.content ?? [], [projectsQuery.data])

  const [selectedProjectId, setSelectedProjectId] = useState('')
  const effectiveProjectId = useMemo(() => {
    if (projects.length === 0) return ''
    if (selectedProjectId && projects.some((project) => project.id === selectedProjectId)) {
      return selectedProjectId
    }
    return projects[0]?.id ?? ''
  }, [projects, selectedProjectId])

  const [statusFilter, setStatusFilter] = useState<'' | SprintStatus>('')
  const [page, setPage] = useState(0)
  const [expandedSprintId, setExpandedSprintId] = useState<string | null>(null)
  const [isCreateOpen, setIsCreateOpen] = useState(false)
  const [editingSprint, setEditingSprint] = useState<SprintResponse | null>(null)
  const [sprintToDelete, setSprintToDelete] = useState<SprintResponse | null>(null)
  const [deleteError, setDeleteError] = useState<string | null>(null)
  const [actionError, setActionError] = useState<string | null>(null)
  const [statusBanner, setStatusBanner] = useState<string | null>(null)
  const [pendingAction, setPendingAction] = useState<{
    sprintId: string
    type: 'start' | 'complete'
  } | null>(null)

  const listParams = useMemo(
    () => ({
      page,
      size: 20,
      sort: 'startDate,DESC',
      ...(statusFilter ? { status: statusFilter } : {}),
    }),
    [page, statusFilter],
  )

  const sprintsQuery = useSprintsQuery(
    activeWorkspaceId,
    effectiveProjectId || null,
    listParams,
  )

  // Track whether the selected project currently has an ACTIVE sprint across any filter view
  const activeSprintCheckQuery = useSprintsQuery(
    activeWorkspaceId,
    effectiveProjectId || null,
    { status: 'ACTIVE', page: 0, size: 1 },
  )

  const startSprint = useStartSprintMutation(activeWorkspaceId ?? '', effectiveProjectId)
  const completeSprint = useCompleteSprintMutation(activeWorkspaceId ?? '', effectiveProjectId)
  const deleteSprint = useDeleteSprintMutation(activeWorkspaceId ?? '', effectiveProjectId)

  const handleProjectChange = (nextProjectId: string) => {
    setSelectedProjectId(nextProjectId)
    setStatusFilter('')
    setPage(0)
    setExpandedSprintId(null)
    setIsCreateOpen(false)
    setEditingSprint(null)
    setSprintToDelete(null)
    setDeleteError(null)
    setActionError(null)
    setStatusBanner(null)
  }

  const handleStatusFilterChange = (nextStatus: '' | SprintStatus) => {
    setStatusFilter(nextStatus)
    setPage(0)
    setActionError(null)
  }

  if (isWorkspaceLoading) {
    return <LoadingState label="Loading workspace..." />
  }

  if (isWorkspaceError || !workspace || !workspaceId) {
    return (
      <div className="space-y-6">
        <PageHeader
          title="Sprints"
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

  const canManageSprints = workspace.role === 'ADMIN' || workspace.role === 'MAINTAINER'
  const selectedProject = projects.find((project) => project.id === effectiveProjectId) ?? null
  const pageData = sprintsQuery.data
  const sprints = pageData?.content ?? []
  const hasOtherActiveSprint =
    (activeSprintCheckQuery.data?.totalElements ?? 0) > 0 ||
    sprints.some((sprint) => sprint.status === 'ACTIVE')

  const handleStartSprint = async (sprint: SprintResponse) => {
    if (pendingAction || startSprint.isPending) return
    setActionError(null)
    setStatusBanner(null)
    setPendingAction({ sprintId: sprint.id, type: 'start' })
    try {
      const updated = await startSprint.mutateAsync(sprint.id)
      setStatusBanner(`Sprint "${updated.name}" is now active.`)
    } catch (error) {
      setActionError(formatSprintErrorMessage(normalizeApiError(error)))
    } finally {
      setPendingAction(null)
    }
  }

  const handleCompleteSprint = async (sprint: SprintResponse) => {
    if (pendingAction || completeSprint.isPending) return
    setActionError(null)
    setStatusBanner(null)
    setPendingAction({ sprintId: sprint.id, type: 'complete' })
    try {
      const updated = await completeSprint.mutateAsync(sprint.id)
      setStatusBanner(`Sprint "${updated.name}" has been completed.`)
    } catch (error) {
      setActionError(formatSprintErrorMessage(normalizeApiError(error)))
    } finally {
      setPendingAction(null)
    }
  }

  const handleConfirmDelete = async () => {
    if (!sprintToDelete || deleteSprint.isPending) return
    setDeleteError(null)
    setActionError(null)
    setStatusBanner(null)
    try {
      const deletedName = sprintToDelete.name
      await deleteSprint.mutateAsync(sprintToDelete.id)
      setSprintToDelete(null)
      setStatusBanner(`Deleted sprint "${deletedName}".`)
    } catch (error) {
      setDeleteError(formatSprintErrorMessage(normalizeApiError(error)))
    }
  }

  return (
    <div className="space-y-6">
      <PageHeader
        title="Sprints"
        description={`Plan iterations and track delivery cycles across projects in ${workspace.name}.`}
        actions={
          canManageSprints && selectedProject ? (
            <Button onClick={() => setIsCreateOpen(true)}>
              <Plus className="h-4 w-4" aria-hidden="true" />
              Plan sprint
            </Button>
          ) : undefined
        }
      />

      {statusBanner && (
        <div
          role="status"
          className="flex items-center justify-between gap-2 rounded-lg border border-emerald-200 bg-emerald-50 px-3.5 py-2.5 text-xs text-emerald-800"
        >
          <span className="flex items-center gap-2 font-medium">
            <CheckCircle2 className="h-4 w-4 shrink-0 text-emerald-600" aria-hidden="true" />
            <span>{statusBanner}</span>
          </span>
          <button
            type="button"
            aria-label="Dismiss notification"
            onClick={() => setStatusBanner(null)}
            className="rounded p-0.5 text-emerald-700 hover:bg-emerald-100 cursor-pointer"
          >
            <X className="h-3.5 w-3.5" aria-hidden="true" />
          </button>
        </div>
      )}

      {actionError && (
        <div
          role="alert"
          className="flex items-center justify-between gap-2 rounded-lg border border-rose-200 bg-rose-50 px-3.5 py-2.5 text-xs text-rose-700"
        >
          <span className="flex items-center gap-2 font-medium">
            <AlertCircle className="h-4 w-4 shrink-0 text-rose-600" aria-hidden="true" />
            <span>{actionError}</span>
          </span>
          <button
            type="button"
            aria-label="Dismiss error"
            onClick={() => setActionError(null)}
            className="rounded p-0.5 text-rose-700 hover:bg-rose-100 cursor-pointer"
          >
            <X className="h-3.5 w-3.5" aria-hidden="true" />
          </button>
        </div>
      )}

      {projectsQuery.isLoading ? (
        <LoadingState label="Loading workspace projects..." />
      ) : projectsQuery.isError ? (
        <Card className="border-rose-200/80">
          <CardContent className="flex flex-col items-center justify-center gap-3 py-12 text-center">
            <AlertCircle className="h-6 w-6 text-rose-600" aria-hidden="true" />
            <div className="space-y-1">
              <h2 className="text-sm font-semibold text-slate-900">Unable to load projects</h2>
              <p className="max-w-md text-xs text-slate-500">
                {normalizeApiError(projectsQuery.error).message}
              </p>
            </div>
            <Button
              variant="secondary"
              size="sm"
              onClick={() => void projectsQuery.refetch()}
              isLoading={projectsQuery.isFetching}
            >
              <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
              Retry
            </Button>
          </CardContent>
        </Card>
      ) : projects.length === 0 ? (
        <EmptyState
          icon={FolderKanban}
          title="No projects in this workspace"
          description="A project must exist in this workspace before sprints can be planned."
          action={
            <Link
              to={`/workspaces/${workspaceId}/projects`}
              className={buttonVariants({ variant: 'secondary', size: 'sm' })}
            >
              Go to projects
            </Link>
          }
        />
      ) : (
        <div className="space-y-4">
          {/* Project selector & status filter bar */}
          <Card>
            <CardContent className="flex flex-col gap-3 pt-5 lg:flex-row lg:items-center lg:justify-between">
              <div className="flex flex-col gap-1.5 sm:flex-row sm:items-center sm:gap-3">
                <label
                  htmlFor="sprints-project-select"
                  className="text-xs font-medium text-slate-700"
                >
                  Project
                </label>
                <select
                  id="sprints-project-select"
                  aria-label="Select project"
                  value={effectiveProjectId}
                  onChange={(e) => handleProjectChange(e.target.value)}
                  className="h-9 w-full rounded-md border border-slate-200 bg-white px-3 text-sm text-slate-900 focus:border-indigo-500 focus:outline-none focus:ring-2 focus:ring-indigo-500/20 sm:w-64"
                >
                  {projects.map((project) => (
                    <option key={project.id} value={project.id}>
                      {project.name} ({project.projectKey})
                    </option>
                  ))}
                </select>
              </div>

              <div
                role="group"
                aria-label="Filter sprints by status"
                className="flex flex-wrap items-center gap-1.5"
              >
                {SPRINT_STATUS_FILTERS.map((filter) => {
                  const isActive = statusFilter === filter.value
                  return (
                    <button
                      key={filter.label}
                      type="button"
                      aria-pressed={isActive}
                      onClick={() => handleStatusFilterChange(filter.value)}
                      className={
                        isActive
                          ? 'rounded-md bg-indigo-600 px-3 py-1.5 text-xs font-medium text-white shadow-2xs cursor-pointer'
                          : 'rounded-md border border-slate-200 bg-white px-3 py-1.5 text-xs font-medium text-slate-600 transition-colors hover:bg-slate-50 hover:text-slate-900 cursor-pointer'
                      }
                    >
                      {filter.label}
                    </button>
                  )
                })}
              </div>
            </CardContent>
          </Card>

          {/* Sprint list */}
          {sprintsQuery.isLoading ? (
            <LoadingState label="Loading sprints..." />
          ) : sprintsQuery.isError ? (
            <Card className="border-rose-200/80">
              <CardContent className="flex flex-col items-center justify-center gap-3 py-12 text-center">
                <AlertCircle className="h-6 w-6 text-rose-600" aria-hidden="true" />
                <div className="space-y-1">
                  <h2 className="text-sm font-semibold text-slate-900">Unable to load sprints</h2>
                  <p className="max-w-md text-xs text-slate-500">
                    {normalizeApiError(sprintsQuery.error).message}
                  </p>
                </div>
                <Button
                  variant="secondary"
                  size="sm"
                  onClick={() => void sprintsQuery.refetch()}
                  isLoading={sprintsQuery.isFetching}
                >
                  <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
                  Retry
                </Button>
              </CardContent>
            </Card>
          ) : sprints.length === 0 ? (
            statusFilter ? (
              <EmptyState
                icon={Layers}
                title={`No ${getSprintStatusLabel(statusFilter).toLowerCase()} sprints`}
                description="No sprints match the selected status filter in this project."
                action={
                  <Button variant="secondary" size="sm" onClick={() => handleStatusFilterChange('')}>
                    Show all sprints
                  </Button>
                }
              />
            ) : (
              <EmptyState
                icon={Layers}
                title="No sprints planned yet"
                description="Plan your first sprint to organize upcoming work and track iteration dates."
                action={
                  canManageSprints && selectedProject ? (
                    <Button size="sm" onClick={() => setIsCreateOpen(true)}>
                      <Plus className="h-3.5 w-3.5" aria-hidden="true" />
                      Plan sprint
                    </Button>
                  ) : undefined
                }
              />
            )
          ) : (
            <div className="space-y-3">
              {sprints.map((sprint) => {
                const actions = getAvailableSprintActions(sprint.status, {
                  hasOtherActiveSprint: sprint.status === 'PLANNED' && hasOtherActiveSprint,
                })
                const isStarting =
                  pendingAction?.sprintId === sprint.id && pendingAction.type === 'start'
                const isCompleting =
                  pendingAction?.sprintId === sprint.id && pendingAction.type === 'complete'
                const isDeleting =
                  deleteSprint.isPending && sprintToDelete?.id === sprint.id
                const isRowBusy = isStarting || isCompleting || isDeleting
                const isExpanded = expandedSprintId === sprint.id

                return (
                  <Card key={sprint.id}>
                    <CardContent className="pt-5">
                      <div className="flex flex-col gap-4 sm:flex-row sm:items-start sm:justify-between">
                        <div className="min-w-0 flex-1 space-y-2">
                          <div className="flex flex-wrap items-center gap-2">
                            <h2 className="break-words text-base font-semibold text-slate-900">
                              {sprint.name}
                            </h2>
                            <SprintStatusBadge status={sprint.status} />
                          </div>

                          {sprint.goal && (
                            <p className="break-words text-sm text-slate-600">{sprint.goal}</p>
                          )}

                          <div className="flex flex-wrap items-center gap-x-4 gap-y-1.5 text-xs text-slate-500">
                            <span className="inline-flex items-center gap-1.5">
                              <Calendar className="h-3.5 w-3.5 text-slate-400" aria-hidden="true" />
                              <span>
                                {formatCalendarDate(sprint.startDate)} –{' '}
                                {formatCalendarDate(sprint.endDate)}
                              </span>
                            </span>
                            <span className="inline-flex items-center gap-1.5">
                              <ListTodo className="h-3.5 w-3.5 text-slate-400" aria-hidden="true" />
                              <span>
                                {sprint.issueCount}{' '}
                                {sprint.issueCount === 1 ? 'issue' : 'issues'}
                              </span>
                            </span>
                          </div>
                        </div>

                        <div className="flex flex-wrap items-center gap-2 sm:shrink-0">
                          <Button
                            type="button"
                            variant="secondary"
                            size="sm"
                            aria-expanded={isExpanded}
                            onClick={() =>
                              setExpandedSprintId((current) =>
                                current === sprint.id ? null : sprint.id,
                              )
                            }
                          >
                            {isExpanded ? (
                              <ChevronUp className="h-3.5 w-3.5" aria-hidden="true" />
                            ) : (
                              <ChevronDown className="h-3.5 w-3.5" aria-hidden="true" />
                            )}
                            {isExpanded ? 'Hide issues' : 'Issues'}
                          </Button>

                          {canManageSprints && actions.canEditDetails && (
                            <Button
                              type="button"
                              variant="secondary"
                              size="sm"
                              disabled={isRowBusy}
                              onClick={() => {
                                setActionError(null)
                                setEditingSprint(sprint)
                              }}
                            >
                              <Pencil className="h-3.5 w-3.5" aria-hidden="true" />
                              Edit
                            </Button>
                          )}

                          {canManageSprints && sprint.status === 'PLANNED' && (
                            <Button
                              type="button"
                              variant="primary"
                              size="sm"
                              isLoading={isStarting}
                              disabled={!actions.canStart || isRowBusy}
                              title={actions.startBlockedReason}
                              onClick={() => void handleStartSprint(sprint)}
                            >
                              <Play className="h-3.5 w-3.5" aria-hidden="true" />
                              Start
                            </Button>
                          )}

                          {canManageSprints && actions.canComplete && (
                            <Button
                              type="button"
                              variant="primary"
                              size="sm"
                              isLoading={isCompleting}
                              disabled={isRowBusy}
                              onClick={() => void handleCompleteSprint(sprint)}
                            >
                              <CheckCircle2 className="h-3.5 w-3.5" aria-hidden="true" />
                              Complete
                            </Button>
                          )}

                          {canManageSprints && actions.canDelete && (
                            <Button
                              type="button"
                              variant="danger"
                              size="sm"
                              disabled={isRowBusy}
                              onClick={() => {
                                setDeleteError(null)
                                setSprintToDelete(sprint)
                              }}
                            >
                              <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
                              Delete
                            </Button>
                          )}
                        </div>
                      </div>

                      {isExpanded && activeWorkspaceId && effectiveProjectId && (
                        <SprintIssuesSection
                          workspaceId={activeWorkspaceId}
                          projectId={effectiveProjectId}
                          sprint={sprint}
                          canManageSprints={canManageSprints}
                          memberNames={memberNames}
                          onStatusMessage={(msg) => setStatusBanner(msg)}
                        />
                      )}
                    </CardContent>
                  </Card>
                )
              })}

              {pageData && pageData.totalPages > 1 && (
                <div className="flex flex-col items-center justify-between gap-3 border-t border-slate-200/80 pt-4 sm:flex-row">
                  <p className="text-xs text-slate-500">
                    Page {pageData.page + 1} of {pageData.totalPages} ({pageData.totalElements}{' '}
                    {pageData.totalElements === 1 ? 'sprint' : 'sprints'})
                  </p>
                  <div className="flex items-center gap-2">
                    <Button
                      type="button"
                      variant="secondary"
                      size="sm"
                      disabled={pageData.first || sprintsQuery.isFetching}
                      onClick={() => setPage((prev) => Math.max(0, prev - 1))}
                    >
                      Previous
                    </Button>
                    <Button
                      type="button"
                      variant="secondary"
                      size="sm"
                      disabled={pageData.last || sprintsQuery.isFetching}
                      onClick={() => setPage((prev) => prev + 1)}
                    >
                      Next
                    </Button>
                  </div>
                </div>
              )}
            </div>
          )}
        </div>
      )}

      {canManageSprints && activeWorkspaceId && effectiveProjectId && (
        <CreateSprintDialog
          workspaceId={activeWorkspaceId}
          projectId={effectiveProjectId}
          open={isCreateOpen}
          onOpenChange={setIsCreateOpen}
          onCreated={(created) => {
            setStatusBanner(`Created sprint "${created.name}".`)
          }}
        />
      )}

      {canManageSprints && activeWorkspaceId && effectiveProjectId && editingSprint && (
        <EditSprintDialog
          key={`${editingSprint.id}-${editingSprint.updatedAt}`}
          workspaceId={activeWorkspaceId}
          projectId={effectiveProjectId}
          sprint={editingSprint}
          open={Boolean(editingSprint)}
          onOpenChange={(open) => {
            if (!open) setEditingSprint(null)
          }}
          onUpdated={(updated) => {
            setStatusBanner(`Updated sprint "${updated.name}".`)
          }}
        />
      )}

      {canManageSprints && (
        <ConfirmDialog
          key={sprintToDelete?.id ?? 'delete-sprint-dialog'}
          open={Boolean(sprintToDelete)}
          onOpenChange={(open) => {
            if (!open && !deleteSprint.isPending) {
              setSprintToDelete(null)
              setDeleteError(null)
            }
          }}
          title="Delete sprint"
          description={
            sprintToDelete
              ? `Permanently delete PLANNED sprint "${sprintToDelete.name}"? This removes its sprint-to-issue associations, leaves the underlying issues intact, and cannot be undone through the current UI.`
              : ''
          }
          confirmLabel="Delete sprint"
          confirmVariant="danger"
          isPending={deleteSprint.isPending}
          errorMessage={deleteError}
          requiredText={sprintToDelete?.name}
          requiredTextLabel={
            sprintToDelete ? `Type "${sprintToDelete.name}" to confirm deletion` : undefined
          }
          onConfirm={handleConfirmDelete}
        />
      )}
    </div>
  )
}
