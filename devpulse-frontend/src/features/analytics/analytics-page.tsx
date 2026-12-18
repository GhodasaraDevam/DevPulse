import { useMemo, useState } from 'react'
import { useIsFetching, useQueryClient } from '@tanstack/react-query'
import { AlertCircle, BarChart3, FolderKanban, RefreshCw } from 'lucide-react'
import { PageHeader } from '@/components/shared/page-header'
import { Button, EmptyState, LoadingState } from '@/components/ui'
import { useProjectsQuery } from '@/features/projects/hooks/use-projects'
import { useActiveWorkspace } from '@/features/workspace/hooks/use-active-workspace'
import { useWorkspaceMembersQuery } from '@/features/workspace/hooks/use-workspaces'
import { normalizeApiError } from '@/lib/api-error'
import { BottlenecksSection } from './components/bottlenecks-section.tsx'
import { BurndownSection } from './components/burndown-section.tsx'
import { CycleTimeSection } from './components/cycle-time-section.tsx'
import { ThroughputSection } from './components/throughput-section.tsx'
import { VelocitySection } from './components/velocity-section.tsx'
import { WorkloadSection } from './components/workload-section.tsx'
import { analyticsKeys, invalidateProjectAnalyticsQueries } from './lib/analytics-query-keys.ts'
import { buildWorkspaceMemberMap } from './lib/member-lookup.ts'

export function AnalyticsPage() {
  const {
    workspaceId,
    workspace,
    isLoading: isWorkspaceLoading,
    isError: isWorkspaceError,
    error: workspaceError,
    refetch: refetchWorkspace,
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

  const memberMap = useMemo(
    () => buildWorkspaceMemberMap(membersQuery.data),
    [membersQuery.data],
  )

  const projects = useMemo(() => projectsQuery.data?.content ?? [], [projectsQuery.data])

  const [selectedProjectId, setSelectedProjectId] = useState('')
  const effectiveProjectId = useMemo(() => {
    if (projects.length === 0) return ''
    if (selectedProjectId && projects.some((p) => p.id === selectedProjectId)) {
      return selectedProjectId
    }
    return projects[0]?.id ?? ''
  }, [projects, selectedProjectId])

  const queryClient = useQueryClient()
  const isFetchingAnalytics = useIsFetching({
    queryKey: analyticsKeys.all(activeWorkspaceId ?? '', effectiveProjectId),
  })

  const projectSelector =
    projects.length > 0 ? (
      <div className="flex flex-wrap items-center gap-2">
        <div className="flex items-center gap-2">
          <label htmlFor="analytics-project-select" className="text-xs font-medium text-slate-600">
            Project
          </label>
          <select
            id="analytics-project-select"
            value={effectiveProjectId}
            onChange={(e) => setSelectedProjectId(e.target.value)}
            className="h-9 rounded-md border border-slate-200 bg-white px-3 text-sm text-slate-900 shadow-2xs focus:border-indigo-500 focus:outline-none focus:ring-2 focus:ring-indigo-500/20"
          >
            {projects.map((project) => (
              <option key={project.id} value={project.id}>
                {project.name} ({project.projectKey})
              </option>
            ))}
          </select>
        </div>
        {activeWorkspaceId && effectiveProjectId && (
          <Button
            type="button"
            variant="outline"
            size="sm"
            isLoading={isFetchingAnalytics > 0}
            onClick={() =>
              void invalidateProjectAnalyticsQueries(
                queryClient,
                activeWorkspaceId,
                effectiveProjectId,
              )
            }
          >
            {isFetchingAnalytics === 0 && (
              <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
            )}
            Refresh
          </Button>
        )}
      </div>
    ) : undefined

  if (isWorkspaceLoading || (Boolean(activeWorkspaceId) && projectsQuery.isLoading)) {
    return (
      <div className="space-y-6">
        <PageHeader
          title="Analytics"
          description="Project delivery metrics including velocity, burndown, throughput, cycle time, workload, and bottlenecks."
        />
        <LoadingState label="Loading project analytics..." />
      </div>
    )
  }

  if (isWorkspaceError) {
    const normalized = normalizeApiError(workspaceError)
    return (
      <div className="space-y-6">
        <PageHeader
          title="Analytics"
          description="Project delivery metrics including velocity, burndown, throughput, cycle time, workload, and bottlenecks."
        />
        <EmptyState
          icon={AlertCircle}
          title="Unable to load workspace"
          description={normalized.message}
          action={
            <Button type="button" variant="outline" size="sm" onClick={() => void refetchWorkspace()}>
              <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
              Retry
            </Button>
          }
        />
      </div>
    )
  }

  if (projectsQuery.isError) {
    const normalized = normalizeApiError(projectsQuery.error)
    return (
      <div className="space-y-6">
        <PageHeader
          title="Analytics"
          description="Project delivery metrics including velocity, burndown, throughput, cycle time, workload, and bottlenecks."
        />
        <EmptyState
          icon={AlertCircle}
          title="Unable to load projects"
          description={normalized.message}
          action={
            <Button
              type="button"
              variant="outline"
              size="sm"
              onClick={() => void projectsQuery.refetch()}
            >
              <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
              Retry
            </Button>
          }
        />
      </div>
    )
  }

  if (!activeWorkspaceId || projects.length === 0 || !effectiveProjectId) {
    return (
      <div className="space-y-6">
        <PageHeader
          title="Analytics"
          description="Project delivery metrics including velocity, burndown, throughput, cycle time, workload, and bottlenecks."
        />
        <EmptyState
          icon={FolderKanban}
          title="No projects in this workspace"
          description="Create a project first to view sprint velocity, burndown, throughput, cycle time, workload, and bottleneck analytics."
        />
      </div>
    )
  }

  return (
    <div className="space-y-6">
      <PageHeader
        title="Analytics"
        description="Project delivery metrics including velocity, burndown, throughput, cycle time, workload, and bottlenecks."
        actions={projectSelector}
      />

      <div
        key={effectiveProjectId}
        className="grid grid-cols-1 gap-6 xl:grid-cols-2"
        aria-label="Project analytics metrics"
      >
        <VelocitySection workspaceId={activeWorkspaceId} projectId={effectiveProjectId} />
        <BurndownSection workspaceId={activeWorkspaceId} projectId={effectiveProjectId} />
        <ThroughputSection workspaceId={activeWorkspaceId} projectId={effectiveProjectId} />
        <CycleTimeSection workspaceId={activeWorkspaceId} projectId={effectiveProjectId} />
        <WorkloadSection
          workspaceId={activeWorkspaceId}
          projectId={effectiveProjectId}
          memberMap={memberMap}
        />
        <BottlenecksSection
          workspaceId={activeWorkspaceId}
          projectId={effectiveProjectId}
          memberMap={memberMap}
        />
      </div>

      {membersQuery.isError && (
        <p className="flex items-center gap-1.5 text-xs text-slate-500">
          <BarChart3 className="h-3.5 w-3.5" aria-hidden="true" />
          Workspace member names could not be loaded; assignee IDs are shown as fallback labels.
        </p>
      )}
    </div>
  )
}
