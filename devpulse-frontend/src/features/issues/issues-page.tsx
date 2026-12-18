import { format } from 'date-fns'
import {
  AlertCircle,
  ArrowLeft,
  Calendar,
  CheckCircle2,
  ChevronLeft,
  ChevronRight,
  CircleDot,
  Clock,
  FolderKanban,
  Plus,
  RefreshCw,
  Search,
  User,
  X,
} from 'lucide-react'
import { useEffect, useMemo, useState } from 'react'
import { Link } from 'react-router-dom'
import { PageHeader } from '@/components/shared/page-header'
import {
  Badge,
  Button,
  Card,
  CardContent,
  EmptyState,
  Input,
  LoadingState,
} from '@/components/ui'
import { buttonVariants } from '@/components/ui/button-variants'
import { CreateIssueDialog } from '@/features/issues/components/create-issue-dialog'
import { IssueDetailDialog } from '@/features/issues/components/issue-detail-dialog'
import { IssuePriorityBadge } from '@/features/issues/components/issue-priority-badge'
import { IssueStatusBadge } from '@/features/issues/components/issue-status-badge'
import { useIssuesQuery } from '@/features/issues/hooks/use-issues'
import { formatIssueDueDate } from '@/features/issues/lib/issue-detail-helpers'
import {
  buildMemberNameMap,
  hasActiveIssueFilters,
  resolveMemberDisplayName,
} from '@/features/issues/lib/issue-list-helpers'
import { useProjectsQuery } from '@/features/projects/hooks/use-projects'
import { useActiveWorkspace } from '@/features/workspace/hooks/use-active-workspace'
import { useWorkspaceMembersQuery } from '@/features/workspace/hooks/use-workspaces'
import { normalizeApiError } from '@/lib/api-error'
import type { IssueListParams, IssuePriority, IssueStatus, IssueType } from '@/types/issue'

const PAGE_SIZE = 20
const DEFAULT_SORT = 'createdAt,DESC'
const SEARCH_DEBOUNCE_MS = 300

const STATUS_OPTIONS: Array<{ value: IssueStatus; label: string }> = [
  { value: 'BACKLOG', label: 'Backlog' },
  { value: 'TODO', label: 'Todo' },
  { value: 'IN_PROGRESS', label: 'In progress' },
  { value: 'IN_REVIEW', label: 'In review' },
  { value: 'DONE', label: 'Done' },
  { value: 'CANCELLED', label: 'Cancelled' },
]

const PRIORITY_OPTIONS: Array<{ value: IssuePriority; label: string }> = [
  { value: 'LOW', label: 'Low' },
  { value: 'MEDIUM', label: 'Medium' },
  { value: 'HIGH', label: 'High' },
  { value: 'CRITICAL', label: 'Critical' },
]

const TYPE_OPTIONS: Array<{ value: IssueType; label: string }> = [
  { value: 'BUG', label: 'Bug' },
  { value: 'FEATURE', label: 'Feature' },
  { value: 'TASK', label: 'Task' },
]

function formatShortDate(value: string): string {
  const parsed = new Date(value)
  if (Number.isNaN(parsed.getTime())) return '—'
  return format(parsed, 'MMM d, yyyy')
}

export function IssuesPage() {
  const {
    workspaceId,
    workspace,
    isLoading: isWorkspaceLoading,
    isError: isWorkspaceError,
    error: workspaceError,
  } = useActiveWorkspace()

  const [prevWorkspaceId, setPrevWorkspaceId] = useState<string | null>(workspaceId)
  const [selectedProjectId, setSelectedProjectId] = useState('')
  const [page, setPage] = useState(0)
  const [searchInput, setSearchInput] = useState('')
  const [debouncedSearch, setDebouncedSearch] = useState('')
  const [statusFilter, setStatusFilter] = useState<IssueStatus | ''>('')
  const [priorityFilter, setPriorityFilter] = useState<IssuePriority | ''>('')
  const [typeFilter, setTypeFilter] = useState<IssueType | ''>('')
  const [assigneeFilter, setAssigneeFilter] = useState('')
  const [isCreateOpen, setIsCreateOpen] = useState(false)
  const [selectedIssueId, setSelectedIssueId] = useState<string | null>(null)
  const [createdBanner, setCreatedBanner] = useState<string | null>(null)

  if (prevWorkspaceId !== workspaceId) {
    setPrevWorkspaceId(workspaceId)
    setSelectedProjectId('')
    setPage(0)
    setSearchInput('')
    setDebouncedSearch('')
    setStatusFilter('')
    setPriorityFilter('')
    setTypeFilter('')
    setAssigneeFilter('')
    setIsCreateOpen(false)
    setSelectedIssueId(null)
    setCreatedBanner(null)
  }

  useEffect(() => {
    const trimmed = searchInput.trim()
    const timer = window.setTimeout(() => {
      setDebouncedSearch((current) => {
        if (current !== trimmed) {
          setPage(0)
        }
        return trimmed
      })
    }, SEARCH_DEBOUNCE_MS)

    return () => window.clearTimeout(timer)
  }, [searchInput])

  const activeWorkspaceId = workspace ? workspaceId : null

  const projectsQuery = useProjectsQuery(activeWorkspaceId, {
    page: 0,
    size: 100,
    sort: 'name,ASC',
  })

  const membersQuery = useWorkspaceMembersQuery(activeWorkspaceId ?? undefined, Boolean(workspace))

  const projects = useMemo(() => projectsQuery.data?.content ?? [], [projectsQuery.data?.content])
  const effectiveProjectId =
    selectedProjectId && projects.some((project) => project.id === selectedProjectId)
      ? selectedProjectId
      : (projects[0]?.id ?? '')

  const listParams: IssueListParams = useMemo(
    () => ({
      page,
      size: PAGE_SIZE,
      sort: DEFAULT_SORT,
      ...(statusFilter ? { status: statusFilter } : {}),
      ...(priorityFilter ? { priority: priorityFilter } : {}),
      ...(typeFilter ? { issueType: typeFilter } : {}),
      ...(assigneeFilter ? { assigneeId: assigneeFilter } : {}),
      ...(debouncedSearch ? { search: debouncedSearch } : {}),
    }),
    [page, statusFilter, priorityFilter, typeFilter, assigneeFilter, debouncedSearch],
  )

  const issuesQuery = useIssuesQuery(
    activeWorkspaceId,
    effectiveProjectId || null,
    listParams,
  )

  const memberNames = useMemo(
    () => buildMemberNameMap(membersQuery.data),
    [membersQuery.data],
  )

  const resetFiltersAndPage = () => {
    setSearchInput('')
    setDebouncedSearch('')
    setStatusFilter('')
    setPriorityFilter('')
    setTypeFilter('')
    setAssigneeFilter('')
    setPage(0)
  }

  const handleProjectChange = (nextProjectId: string) => {
    setSelectedProjectId(nextProjectId)
    setIsCreateOpen(false)
    setSelectedIssueId(null)
    setCreatedBanner(null)
    resetFiltersAndPage()
  }

  if (isWorkspaceLoading) {
    return <LoadingState label="Loading workspace..." />
  }

  if (isWorkspaceError || !workspace || !workspaceId) {
    return (
      <div className="space-y-6">
        <PageHeader
          title="Issues"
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

  const filtersActive = hasActiveIssueFilters(listParams)
  const pageData = issuesQuery.data
  const selectedProject = projects.find((project) => project.id === effectiveProjectId) ?? null

  return (
    <div className="space-y-6">
      <PageHeader
        title="Issues"
        description={`Browse and filter issues across projects in ${workspace.name}.`}
        actions={
          selectedProject ? (
            <Button onClick={() => setIsCreateOpen(true)}>
              <Plus className="h-4 w-4" aria-hidden="true" />
              New issue
            </Button>
          ) : undefined
        }
      />

      {createdBanner && (
        <div
          role="status"
          className="flex items-center justify-between gap-2 rounded-lg border border-emerald-200 bg-emerald-50 px-3.5 py-2.5 text-xs text-emerald-800"
        >
          <span className="flex items-center gap-2 font-medium">
            <CheckCircle2 className="h-4 w-4 shrink-0 text-emerald-600" aria-hidden="true" />
            <span>{createdBanner}</span>
          </span>
          <button
            type="button"
            aria-label="Dismiss notification"
            onClick={() => setCreatedBanner(null)}
            className="rounded p-0.5 text-emerald-700 hover:bg-emerald-100 cursor-pointer"
          >
            <X className="h-3.5 w-3.5" aria-hidden="true" />
          </button>
        </div>
      )}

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
              <p className="max-w-md text-xs text-slate-500">
                {normalizeApiError(projectsQuery.error).message}
              </p>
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
      ) : projects.length === 0 ? (
        <EmptyState
          icon={FolderKanban}
          title="No projects in this workspace"
          description="A project must exist in this workspace before issues can be viewed."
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
          <Card>
            <CardContent className="space-y-4 pt-5">
              <div className="grid grid-cols-1 gap-3 md:grid-cols-12">
                <div className="md:col-span-4">
                  <label
                    htmlFor="issues-project-select"
                    className="mb-1 block text-xs font-medium text-slate-700"
                  >
                    Project
                  </label>
                  <select
                    id="issues-project-select"
                    aria-label="Select project"
                    value={effectiveProjectId}
                    onChange={(e) => handleProjectChange(e.target.value)}
                    className="h-9 w-full rounded-md border border-slate-200 bg-white px-2.5 text-sm text-slate-900 shadow-xs focus-visible:border-indigo-500 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-indigo-500/20"
                  >
                    {projects.map((project) => (
                      <option key={project.id} value={project.id}>
                        {project.name} ({project.projectKey})
                      </option>
                    ))}
                  </select>
                </div>

                <div className="md:col-span-8">
                  <label
                    htmlFor="issues-search-input"
                    className="mb-1 block text-xs font-medium text-slate-700"
                  >
                    Search
                  </label>
                  <div className="relative">
                    <Search
                      className="pointer-events-none absolute top-2.5 left-3 h-4 w-4 text-slate-400"
                      aria-hidden="true"
                    />
                    <Input
                      id="issues-search-input"
                      type="search"
                      placeholder="Search by issue title or key..."
                      value={searchInput}
                      onChange={(e) => setSearchInput(e.target.value)}
                      className="pl-9"
                    />
                  </div>
                </div>
              </div>

              <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-4">
                <div>
                  <label
                    htmlFor="issues-status-filter"
                    className="mb-1 block text-xs font-medium text-slate-700"
                  >
                    Status
                  </label>
                  <select
                    id="issues-status-filter"
                    aria-label="Filter by status"
                    value={statusFilter}
                    onChange={(e) => {
                      setStatusFilter(e.target.value as IssueStatus | '')
                      setPage(0)
                    }}
                    className="h-9 w-full rounded-md border border-slate-200 bg-white px-2.5 text-xs text-slate-700 shadow-xs focus-visible:border-indigo-500 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-indigo-500/20"
                  >
                    <option value="">All statuses</option>
                    {STATUS_OPTIONS.map((option) => (
                      <option key={option.value} value={option.value}>
                        {option.label}
                      </option>
                    ))}
                  </select>
                </div>

                <div>
                  <label
                    htmlFor="issues-priority-filter"
                    className="mb-1 block text-xs font-medium text-slate-700"
                  >
                    Priority
                  </label>
                  <select
                    id="issues-priority-filter"
                    aria-label="Filter by priority"
                    value={priorityFilter}
                    onChange={(e) => {
                      setPriorityFilter(e.target.value as IssuePriority | '')
                      setPage(0)
                    }}
                    className="h-9 w-full rounded-md border border-slate-200 bg-white px-2.5 text-xs text-slate-700 shadow-xs focus-visible:border-indigo-500 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-indigo-500/20"
                  >
                    <option value="">All priorities</option>
                    {PRIORITY_OPTIONS.map((option) => (
                      <option key={option.value} value={option.value}>
                        {option.label}
                      </option>
                    ))}
                  </select>
                </div>

                <div>
                  <label
                    htmlFor="issues-type-filter"
                    className="mb-1 block text-xs font-medium text-slate-700"
                  >
                    Type
                  </label>
                  <select
                    id="issues-type-filter"
                    aria-label="Filter by issue type"
                    value={typeFilter}
                    onChange={(e) => {
                      setTypeFilter(e.target.value as IssueType | '')
                      setPage(0)
                    }}
                    className="h-9 w-full rounded-md border border-slate-200 bg-white px-2.5 text-xs text-slate-700 shadow-xs focus-visible:border-indigo-500 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-indigo-500/20"
                  >
                    <option value="">All types</option>
                    {TYPE_OPTIONS.map((option) => (
                      <option key={option.value} value={option.value}>
                        {option.label}
                      </option>
                    ))}
                  </select>
                </div>

                <div>
                  <label
                    htmlFor="issues-assignee-filter"
                    className="mb-1 block text-xs font-medium text-slate-700"
                  >
                    Assignee
                  </label>
                  <select
                    id="issues-assignee-filter"
                    aria-label="Filter by assignee"
                    value={assigneeFilter}
                    onChange={(e) => {
                      setAssigneeFilter(e.target.value)
                      setPage(0)
                    }}
                    className="h-9 w-full rounded-md border border-slate-200 bg-white px-2.5 text-xs text-slate-700 shadow-xs focus-visible:border-indigo-500 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-indigo-500/20"
                  >
                    <option value="">All assignees</option>
                    {(membersQuery.data ?? []).map((member) => (
                      <option key={member.userId} value={member.userId}>
                        {member.fullName}
                      </option>
                    ))}
                  </select>
                </div>
              </div>

              {filtersActive && (
                <div className="flex items-center justify-between border-t border-slate-100 pt-3">
                  <span className="text-xs text-slate-500">
                    Showing filtered issues
                    {selectedProject ? ` in ${selectedProject.projectKey}` : ''}
                  </span>
                  <Button type="button" variant="ghost" size="sm" onClick={resetFiltersAndPage}>
                    <X className="h-3.5 w-3.5" aria-hidden="true" />
                    Clear filters
                  </Button>
                </div>
              )}
            </CardContent>
          </Card>

          {issuesQuery.isLoading ? (
            <LoadingState label="Loading issues..." />
          ) : issuesQuery.isError ? (
            <Card className="border-rose-200/80">
              <CardContent className="flex flex-col items-center justify-center gap-3 py-10 text-center">
                <div className="flex h-10 w-10 items-center justify-center rounded-lg border border-rose-200 bg-rose-50 text-rose-600">
                  <AlertCircle className="h-5 w-5" aria-hidden="true" />
                </div>
                <div className="space-y-1">
                  <h2 className="text-sm font-semibold text-slate-900">Unable to load issues</h2>
                  <p className="max-w-md text-xs text-slate-500">
                    {normalizeApiError(issuesQuery.error).message}
                  </p>
                </div>
                <Button
                  variant="secondary"
                  size="sm"
                  onClick={() => void issuesQuery.refetch()}
                  isLoading={issuesQuery.isFetching}
                  disabled={issuesQuery.isFetching}
                >
                  <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
                  Retry
                </Button>
              </CardContent>
            </Card>
          ) : !pageData || pageData.content.length === 0 ? (
            filtersActive ? (
              <EmptyState
                icon={CircleDot}
                title="No matching issues"
                description="No issues match the current search and filter criteria."
                action={
                  <Button type="button" variant="secondary" size="sm" onClick={resetFiltersAndPage}>
                    Clear filters
                  </Button>
                }
              />
            ) : (
              <EmptyState
                icon={CircleDot}
                title="No issues yet"
                description={
                  selectedProject
                    ? `No issues have been created in ${selectedProject.name} (${selectedProject.projectKey}) yet.`
                    : 'No issues have been created in this project yet.'
                }
                action={
                  selectedProject ? (
                    <Button onClick={() => setIsCreateOpen(true)}>
                      <Plus className="h-4 w-4" aria-hidden="true" />
                      New issue
                    </Button>
                  ) : undefined
                }
              />
            )
          ) : (
            <div className="space-y-4">
              <Card>
                <div className="divide-y divide-slate-100">
                  {pageData.content.map((issue) => {
                    const assigneeName = resolveMemberDisplayName(
                      memberNames,
                      issue.assigneeId,
                      'Unassigned',
                    )
                    const reporterName = resolveMemberDisplayName(
                      memberNames,
                      issue.reporterId,
                      'Unknown member',
                    )

                    return (
                      <div key={issue.id} className="space-y-2.5 p-4 sm:p-5">
                        <div className="flex flex-wrap items-start justify-between gap-3">
                          <div className="min-w-0 flex-1 space-y-1">
                            <div className="flex flex-wrap items-center gap-2">
                              <span className="inline-flex items-center rounded border border-slate-200 bg-slate-50 px-1.5 py-0.5 font-mono text-[11px] font-medium text-slate-700">
                                {issue.issueKey}
                              </span>
                              <Badge variant="outline" className="text-[11px]">
                                {issue.issueType}
                              </Badge>
                              <button
                                type="button"
                                onClick={() => setSelectedIssueId(issue.id)}
                                className="rounded text-left text-sm font-semibold text-slate-900 transition-colors hover:text-indigo-600 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-indigo-500 cursor-pointer"
                              >
                                {issue.title}
                              </button>
                            </div>
                            {issue.description && (
                              <p className="line-clamp-2 text-xs leading-relaxed text-slate-600">
                                {issue.description}
                              </p>
                            )}
                          </div>

                          <div className="flex shrink-0 flex-wrap items-center gap-2">
                            <IssuePriorityBadge priority={issue.priority} />
                            <IssueStatusBadge status={issue.status} />
                          </div>
                        </div>

                        <div className="flex flex-wrap items-center gap-x-5 gap-y-1.5 text-xs text-slate-500">
                          <span className="inline-flex items-center gap-1.5">
                            <User className="h-3.5 w-3.5 text-slate-400" aria-hidden="true" />
                            <span>
                              Assignee:{' '}
                              <span className="font-medium text-slate-700">{assigneeName}</span>
                            </span>
                          </span>
                          <span>
                            Reporter:{' '}
                            <span className="font-medium text-slate-700">{reporterName}</span>
                          </span>
                          {issue.dueDate && (
                            <span className="inline-flex items-center gap-1.5">
                              <Clock className="h-3.5 w-3.5 text-slate-400" aria-hidden="true" />
                              <span>Due {formatIssueDueDate(issue.dueDate)}</span>
                            </span>
                          )}
                          <span className="inline-flex items-center gap-1.5">
                            <Calendar className="h-3.5 w-3.5 text-slate-400" aria-hidden="true" />
                            <span>Created {formatShortDate(issue.createdAt)}</span>
                          </span>
                        </div>
                      </div>
                    )
                  })}
                </div>
              </Card>

              <div className="flex flex-wrap items-center justify-between gap-3 border-t border-slate-200/80 pt-4">
                <p className="text-xs text-slate-500">
                  Page {pageData.page + 1} of {Math.max(pageData.totalPages, 1)} (
                  {pageData.totalElements}{' '}
                  {pageData.totalElements === 1 ? 'issue' : 'issues'})
                </p>
                <div className="flex items-center gap-2">
                  <Button
                    type="button"
                    variant="secondary"
                    size="sm"
                    disabled={pageData.first || issuesQuery.isFetching}
                    onClick={() => setPage((prev) => Math.max(0, prev - 1))}
                  >
                    <ChevronLeft className="h-3.5 w-3.5" aria-hidden="true" />
                    Previous
                  </Button>
                  <Button
                    type="button"
                    variant="secondary"
                    size="sm"
                    disabled={pageData.last || issuesQuery.isFetching}
                    onClick={() => setPage((prev) => prev + 1)}
                  >
                    Next
                    <ChevronRight className="h-3.5 w-3.5" aria-hidden="true" />
                  </Button>
                </div>
              </div>
            </div>
          )}
        </div>
      )}

      {selectedProject && (
        <CreateIssueDialog
          workspaceId={workspaceId}
          projectId={selectedProject.id}
          projectName={selectedProject.name}
          projectKey={selectedProject.projectKey}
          open={isCreateOpen}
          onOpenChange={setIsCreateOpen}
          onCreated={(created) => {
            setPage(0)
            setCreatedBanner(`Created issue ${created.issueKey}: ${created.title}`)
          }}
        />
      )}
      {selectedProject && (
        <IssueDetailDialog
          workspaceId={workspaceId}
          projectId={selectedProject.id}
          issueId={selectedIssueId}
          open={Boolean(selectedIssueId)}
          onOpenChange={(open) => {
            if (!open) {
              setSelectedIssueId(null)
            }
          }}
        />
      )}
    </div>
  )
}
