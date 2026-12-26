import { useMemo, useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import {
  AlertCircle,
  ArrowUpDown,
  Bug,
  Download,
  Plus,
  RefreshCw,
  Search,
  X,
} from 'lucide-react'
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
import { useAuth } from '@/features/auth/hooks/use-auth'
import { useProjectsQuery } from '@/features/projects/hooks/use-projects'
import { useActiveWorkspace } from '@/features/workspace/hooks/use-active-workspace'
import { useWorkspaceMembersQuery } from '@/features/workspace/hooks/use-workspaces'
import { normalizeApiError } from '@/lib/api-error'
import { defectApi } from './api/defect-api'
import { useBulkDefectMutation, useDefectsQuery } from './hooks/use-defects'
import { canCreateDefect } from './lib/defect-transitions'
import { CreateDefectDialog } from './components/create-defect-dialog'
import {
  DefectPriorityBadge,
  DefectSeverityBadge,
  DefectStatusBadge,
} from './components/defect-badges'
import type {
  DefectBulkActionResponse,
  DefectBulkActionType,
  DefectEnvironment,
  DefectListParams,
  DefectPriority,
  DefectSeverity,
  DefectStatus,
} from '@/types/defect'
import type { EffectiveQaRole } from '@/types/workspace'

const STATUSES: DefectStatus[] = [
  'NEW', 'TRIAGED', 'IN_PROGRESS', 'PENDING_QA_REVIEW', 'RESOLVED', 'VERIFIED',
  'CLOSED', 'REOPENED', 'NOT_A_BUG', 'DUPLICATE', 'DEFERRED', 'CANNOT_REPRODUCE',
]
const SEVERITIES: DefectSeverity[] = ['BLOCKER', 'CRITICAL', 'MAJOR', 'MINOR', 'TRIVIAL']
const PRIORITIES: DefectPriority[] = ['CRITICAL', 'HIGH', 'MEDIUM', 'LOW']
const ENVIRONMENTS: DefectEnvironment[] = ['DEV', 'QA', 'STAGING', 'UAT', 'PROD']

export function DefectsPage() {
  const navigate = useNavigate()
  const { user } = useAuth()
  const { workspaceId, workspace } = useActiveWorkspace()
  const projectsQuery = useProjectsQuery(workspaceId ?? undefined, { page: 0, size: 100 })
  const membersQuery = useWorkspaceMembersQuery(workspaceId ?? undefined, Boolean(workspaceId))

  const [search, setSearch] = useState('')
  const [projectId, setProjectId] = useState('')
  const [statusFilter, setStatusFilter] = useState<DefectStatus | ''>('')
  const [severityFilter, setSeverityFilter] = useState<DefectSeverity | ''>('')
  const [priorityFilter, setPriorityFilter] = useState<DefectPriority | ''>('')
  const [environmentFilter, setEnvironmentFilter] = useState<DefectEnvironment | ''>('')
  const [assigneeId, setAssigneeId] = useState('')
  const [qaOwnerId, setQaOwnerId] = useState('')
  const [createdFrom, setCreatedFrom] = useState('')
  const [includeArchived, setIncludeArchived] = useState(false)
  const [sort, setSort] = useState('createdAt,DESC')
  const [page, setPage] = useState(0)
  const [pageSize, setPageSize] = useState(25)
  const [isCreateOpen, setIsCreateOpen] = useState(false)
  const [selectedIds, setSelectedIds] = useState<Set<string>>(new Set())
  const [bulkAction, setBulkAction] = useState<DefectBulkActionType>('SET_PRIORITY')
  const [bulkPriority, setBulkPriority] = useState<DefectPriority>('HIGH')
  const [bulkSeverity, setBulkSeverity] = useState<DefectSeverity>('MAJOR')
  const [bulkUserId, setBulkUserId] = useState('')
  const [bulkNotes, setBulkNotes] = useState('')
  const [bulkResult, setBulkResult] = useState<DefectBulkActionResponse | null>(null)
  const [exportError, setExportError] = useState<string | null>(null)

  const currentMember = useMemo(
    () => membersQuery.data?.find((m) => m.userId === user?.id),
    [membersQuery.data, user?.id],
  )
  const effectiveQaRole: EffectiveQaRole =
    workspace?.role === 'ADMIN' ? 'ADMIN' : currentMember?.effectiveQaRole ?? 'NONE'

  const memberNameMap = useMemo(() => {
    const map = new Map<string, string>()
    membersQuery.data?.forEach((m) => map.set(m.userId, m.fullName))
    return map
  }, [membersQuery.data])

  const projectKeyMap = useMemo(() => {
    const map = new Map<string, string>()
    projectsQuery.data?.content.forEach((p) => map.set(p.id, p.projectKey))
    return map
  }, [projectsQuery.data])

  const params: DefectListParams = useMemo(
    () => ({
      projectIds: projectId ? [projectId] : undefined,
      statuses: statusFilter ? [statusFilter] : undefined,
      severities: severityFilter ? [severityFilter] : undefined,
      priorities: priorityFilter ? [priorityFilter] : undefined,
      environments: environmentFilter ? [environmentFilter] : undefined,
      assigneeId: assigneeId || undefined,
      qaOwnerId: qaOwnerId || undefined,
      createdFrom: createdFrom ? `${createdFrom}T00:00:00Z` : undefined,
      includeArchived,
      search: search.trim() || undefined,
      page,
      size: pageSize,
      sort,
    }),
    [
      projectId, statusFilter, severityFilter, priorityFilter, environmentFilter,
      assigneeId, qaOwnerId, createdFrom, includeArchived, search, page, pageSize, sort,
    ],
  )

  const defectsQuery = useDefectsQuery(workspaceId ?? undefined, params)
  const bulkMutation = useBulkDefectMutation(workspaceId ?? '')
  const rows = defectsQuery.data?.content ?? []

  const clearFilters = () => {
    setSearch('')
    setProjectId('')
    setStatusFilter('')
    setSeverityFilter('')
    setPriorityFilter('')
    setEnvironmentFilter('')
    setAssigneeId('')
    setQaOwnerId('')
    setCreatedFrom('')
    setIncludeArchived(false)
    setPage(0)
  }

  const toggleRow = (id: string) => {
    setSelectedIds((prev) => {
      const next = new Set(prev)
      if (next.has(id)) next.delete(id)
      else next.add(id)
      return next
    })
  }

  const toggleAllVisible = () => {
    if (rows.length > 0 && rows.every((r) => selectedIds.has(r.id))) {
      setSelectedIds(new Set())
    } else {
      setSelectedIds(new Set(rows.map((r) => r.id)))
    }
  }

  const handleBulkSubmit = async () => {
    if (!workspaceId || selectedIds.size === 0) return
    setBulkResult(null)
    const items = rows
      .filter((r) => selectedIds.has(r.id))
      .map((r) => ({ defectId: r.id, version: r.version }))
    try {
      const res = await bulkMutation.mutateAsync({
        action: bulkAction,
        items,
        priority: bulkAction === 'SET_PRIORITY' ? bulkPriority : undefined,
        severity: bulkAction === 'SET_SEVERITY' ? bulkSeverity : undefined,
        assigneeId: bulkAction === 'ASSIGN_DEVELOPER' ? bulkUserId || undefined : undefined,
        qaOwnerId: bulkAction === 'ASSIGN_QA_OWNER' ? bulkUserId || undefined : undefined,
        resolutionNotes: bulkAction === 'DEFER' ? bulkNotes.trim() || undefined : undefined,
      })
      setBulkResult(res)
      setSelectedIds(new Set())
    } catch (err) {
      setExportError(normalizeApiError(err).message)
    }
  }

  const handleExportCsv = async () => {
    if (!workspaceId) return
    setExportError(null)
    try {
      const blob = await defectApi.exportCsv(workspaceId, params)
      const url = URL.createObjectURL(blob)
      const a = document.createElement('a')
      a.href = url
      a.download = 'defects-export.csv'
      a.click()
      URL.revokeObjectURL(url)
    } catch (err) {
      setExportError(normalizeApiError(err).message)
    }
  }

  const canBulk =
    effectiveQaRole === 'ADMIN' ||
    effectiveQaRole === 'QA_LEAD' ||
    effectiveQaRole === 'PROJECT_MANAGER'

  return (
    <div className="space-y-4">
      <PageHeader
        title="QA Bug Register"
        description="Workspace-wide defect register with explicit QA vs. developer ownership and strict verification gates."
        actions={
          <div className="flex flex-wrap items-center gap-2">
            <Button type="button" variant="outline" size="sm" onClick={handleExportCsv}>
              <Download className="h-3.5 w-3.5" aria-hidden="true" />
              Export CSV
            </Button>
            {canCreateDefect(effectiveQaRole) && (
              <Button
                type="button"
                size="sm"
                onClick={() => setIsCreateOpen(true)}
                disabled={!projectsQuery.data?.content.length}
              >
                <Plus className="h-3.5 w-3.5" aria-hidden="true" />
                Report Defect
              </Button>
            )}
          </div>
        }
      />

      {exportError && (
        <div role="alert" className="flex items-center justify-between rounded-md border border-rose-200 bg-rose-50 px-3 py-2 text-xs text-rose-700">
          <span>{exportError}</span>
          <button type="button" onClick={() => setExportError(null)} aria-label="Dismiss error">
            <X className="h-3.5 w-3.5" />
          </button>
        </div>
      )}

      {bulkResult && (
        <div role="status" className="rounded-md border border-indigo-200 bg-indigo-50 p-3 text-xs text-slate-800">
          <div className="flex items-center justify-between">
            <p className="font-semibold">
              Bulk operation completed: {bulkResult.succeeded} succeeded, {bulkResult.failed} failed (total {bulkResult.total}).
            </p>
            <button type="button" onClick={() => setBulkResult(null)} aria-label="Dismiss bulk results">
              <X className="h-3.5 w-3.5" />
            </button>
          </div>
          {bulkResult.failed > 0 && (
            <ul className="mt-2 list-disc space-y-0.5 pl-4 text-rose-700">
              {bulkResult.results
                .filter((r) => r.status === 'FAILED')
                .map((r) => (
                  <li key={r.defectId}>
                    <span className="font-mono">{r.defectId.slice(0, 8)}</span>: {r.errorCode} — {r.message}
                  </li>
                ))}
            </ul>
          )}
        </div>
      )}

      {/* Filter toolbar */}
      <Card>
        <CardContent className="space-y-3 pt-4">
          <div className="grid grid-cols-1 gap-2 sm:grid-cols-2 lg:grid-cols-5">
            <div className="relative lg:col-span-2">
              <Search className="pointer-events-none absolute top-2.5 left-2.5 h-3.5 w-3.5 text-slate-400" aria-hidden="true" />
              <Input
                aria-label="Search defects"
                value={search}
                onChange={(e) => {
                  setSearch(e.target.value)
                  setPage(0)
                }}
                placeholder="Search key, title, module, or build..."
                className="h-8 pl-8 text-xs"
              />
            </div>
            <select
              aria-label="Filter by project"
              value={projectId}
              onChange={(e) => { setProjectId(e.target.value); setPage(0) }}
              className="h-8 rounded-md border border-slate-200 bg-white px-2 text-xs text-slate-700"
            >
              <option value="">All projects</option>
              {projectsQuery.data?.content.map((p) => (
                <option key={p.id} value={p.id}>{p.projectKey} — {p.name}</option>
              ))}
            </select>
            <select
              aria-label="Filter by status"
              value={statusFilter}
              onChange={(e) => { setStatusFilter(e.target.value as DefectStatus | ''); setPage(0) }}
              className="h-8 rounded-md border border-slate-200 bg-white px-2 text-xs text-slate-700"
            >
              <option value="">All statuses</option>
              {STATUSES.map((s) => <option key={s} value={s}>{s}</option>)}
            </select>
            <select
              aria-label="Sort defects"
              value={sort}
              onChange={(e) => { setSort(e.target.value); setPage(0) }}
              className="h-8 rounded-md border border-slate-200 bg-white px-2 text-xs text-slate-700"
            >
              <option value="createdAt,DESC">Newest first</option>
              <option value="updatedAt,DESC">Recently updated</option>
              <option value="severity,ASC">Severity</option>
              <option value="priority,ASC">Priority</option>
              <option value="reopenCount,DESC">Most reopened</option>
              <option value="dueDate,ASC">Due date</option>
            </select>
          </div>

          <div className="grid grid-cols-2 gap-2 sm:grid-cols-3 lg:grid-cols-6">
            <select
              aria-label="Filter by severity"
              value={severityFilter}
              onChange={(e) => { setSeverityFilter(e.target.value as DefectSeverity | ''); setPage(0) }}
              className="h-8 rounded-md border border-slate-200 bg-white px-2 text-xs text-slate-700"
            >
              <option value="">All severities</option>
              {SEVERITIES.map((s) => <option key={s} value={s}>{s}</option>)}
            </select>
            <select
              aria-label="Filter by priority"
              value={priorityFilter}
              onChange={(e) => { setPriorityFilter(e.target.value as DefectPriority | ''); setPage(0) }}
              className="h-8 rounded-md border border-slate-200 bg-white px-2 text-xs text-slate-700"
            >
              <option value="">All priorities</option>
              {PRIORITIES.map((p) => <option key={p} value={p}>{p}</option>)}
            </select>
            <select
              aria-label="Filter by environment"
              value={environmentFilter}
              onChange={(e) => { setEnvironmentFilter(e.target.value as DefectEnvironment | ''); setPage(0) }}
              className="h-8 rounded-md border border-slate-200 bg-white px-2 text-xs text-slate-700"
            >
              <option value="">All environments</option>
              {ENVIRONMENTS.map((env) => <option key={env} value={env}>{env}</option>)}
            </select>
            <select
              aria-label="Filter by developer assignee"
              value={assigneeId}
              onChange={(e) => { setAssigneeId(e.target.value); setPage(0) }}
              className="h-8 rounded-md border border-slate-200 bg-white px-2 text-xs text-slate-700"
            >
              <option value="">Any assignee</option>
              {membersQuery.data?.map((m) => (
                <option key={m.userId} value={m.userId}>{m.fullName}</option>
              ))}
            </select>
            <select
              aria-label="Filter by QA owner"
              value={qaOwnerId}
              onChange={(e) => { setQaOwnerId(e.target.value); setPage(0) }}
              className="h-8 rounded-md border border-slate-200 bg-white px-2 text-xs text-slate-700"
            >
              <option value="">Any QA owner</option>
              {membersQuery.data?.map((m) => (
                <option key={m.userId} value={m.userId}>{m.fullName}</option>
              ))}
            </select>
            <input
              type="date"
              aria-label="Created from date"
              value={createdFrom}
              onChange={(e) => { setCreatedFrom(e.target.value); setPage(0) }}
              className="h-8 rounded-md border border-slate-200 bg-white px-2 text-xs text-slate-700"
            />
          </div>

          <div className="flex flex-wrap items-center justify-between gap-2 text-xs">
            <label className="flex items-center gap-2 text-slate-600">
              <input
                type="checkbox"
                checked={includeArchived}
                onChange={(e) => { setIncludeArchived(e.target.checked); setPage(0) }}
                className="rounded border-slate-300"
              />
              Include archived defects
            </label>
            <div className="flex items-center gap-2">
              <Badge variant="outline">Your QA Role: {effectiveQaRole}</Badge>
              <Button type="button" variant="ghost" size="sm" onClick={clearFilters}>
                Clear filters
              </Button>
            </div>
          </div>
        </CardContent>
      </Card>

      {/* Bulk action bar */}
      {canBulk && selectedIds.size > 0 && (
        <div className="flex flex-wrap items-center gap-2 rounded-md border border-indigo-200 bg-indigo-50/90 px-3 py-2 text-xs">
          <span className="font-semibold text-indigo-900">{selectedIds.size} selected</span>
          <select
            aria-label="Bulk action"
            value={bulkAction}
            onChange={(e) => setBulkAction(e.target.value as DefectBulkActionType)}
            className="h-7 rounded border border-indigo-200 bg-white px-2 text-xs"
          >
            <option value="SET_PRIORITY">Set Priority</option>
            <option value="SET_SEVERITY">Set Severity</option>
            <option value="ASSIGN_DEVELOPER">Assign Developer</option>
            <option value="ASSIGN_QA_OWNER">Assign QA Owner</option>
            <option value="DEFER">Defer</option>
            <option value="VERIFY">Verify</option>
            <option value="CLOSE">Close</option>
          </select>
          {bulkAction === 'SET_PRIORITY' && (
            <select aria-label="Bulk priority" value={bulkPriority} onChange={(e) => setBulkPriority(e.target.value as DefectPriority)} className="h-7 rounded border border-slate-200 bg-white px-2 text-xs">
              {PRIORITIES.map((p) => <option key={p} value={p}>{p}</option>)}
            </select>
          )}
          {bulkAction === 'SET_SEVERITY' && (
            <select aria-label="Bulk severity" value={bulkSeverity} onChange={(e) => setBulkSeverity(e.target.value as DefectSeverity)} className="h-7 rounded border border-slate-200 bg-white px-2 text-xs">
              {SEVERITIES.map((s) => <option key={s} value={s}>{s}</option>)}
            </select>
          )}
          {(bulkAction === 'ASSIGN_DEVELOPER' || bulkAction === 'ASSIGN_QA_OWNER') && (
            <select aria-label="Bulk user" value={bulkUserId} onChange={(e) => setBulkUserId(e.target.value)} className="h-7 rounded border border-slate-200 bg-white px-2 text-xs">
              <option value="">Select member...</option>
              {membersQuery.data?.map((m) => <option key={m.userId} value={m.userId}>{m.fullName}</option>)}
            </select>
          )}
          {bulkAction === 'DEFER' && (
            <Input
              aria-label="Bulk defer notes"
              value={bulkNotes}
              onChange={(e) => setBulkNotes(e.target.value)}
              placeholder="Reason (min 10 chars)"
              className="h-7 w-48 text-xs"
            />
          )}
          <Button type="button" size="sm" isLoading={bulkMutation.isPending} onClick={handleBulkSubmit}>
            Apply
          </Button>
          <Button type="button" variant="ghost" size="sm" onClick={() => setSelectedIds(new Set())}>
            Cancel
          </Button>
        </div>
      )}

      {/* Dense Bug Register Table */}
      <Card>
        {defectsQuery.isLoading ? (
          <div className="p-8"><LoadingState label="Loading bug register..." /></div>
        ) : defectsQuery.isError ? (
          <CardContent className="flex flex-col items-center gap-3 py-10 text-center">
            <AlertCircle className="h-6 w-6 text-rose-500" aria-hidden="true" />
            <p className="text-sm text-slate-700">{normalizeApiError(defectsQuery.error).message}</p>
            <Button type="button" variant="outline" size="sm" onClick={() => void defectsQuery.refetch()}>
              <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
              Retry
            </Button>
          </CardContent>
        ) : rows.length === 0 ? (
          <EmptyState
            icon={Bug}
            title="No defects match your filters"
            description="Adjust filters or report a new QA defect to populate the register."
          />
        ) : (
          <>
            <div className="overflow-x-auto">
              <table className="min-w-full divide-y divide-slate-200 text-left text-xs">
                <thead className="bg-slate-50 text-[11px] font-semibold tracking-wider text-slate-500 uppercase">
                  <tr>
                    {canBulk && (
                      <th className="w-8 px-3 py-2.5">
                        <input
                          type="checkbox"
                          aria-label="Select all visible defects"
                          checked={rows.length > 0 && rows.every((r) => selectedIds.has(r.id))}
                          onChange={toggleAllVisible}
                        />
                      </th>
                    )}
                    <th className="px-3 py-2.5">Key</th>
                    <th className="px-3 py-2.5">Title</th>
                    <th className="px-3 py-2.5">Status</th>
                    <th className="px-3 py-2.5">Severity</th>
                    <th className="px-3 py-2.5">Priority</th>
                    <th className="px-3 py-2.5">Env / Build</th>
                    <th className="px-3 py-2.5">Developer</th>
                    <th className="px-3 py-2.5">QA Owner</th>
                    <th className="px-3 py-2.5 text-right">
                      <span className="inline-flex items-center gap-1">
                        Reopens <ArrowUpDown className="h-3 w-3" aria-hidden="true" />
                      </span>
                    </th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100 bg-white">
                  {rows.map((d) => (
                    <tr key={d.id} className="hover:bg-slate-50/80">
                      {canBulk && (
                        <td className="px-3 py-2.5">
                          <input
                            type="checkbox"
                            aria-label={`Select ${d.defectKey}`}
                            checked={selectedIds.has(d.id)}
                            onChange={() => toggleRow(d.id)}
                          />
                        </td>
                      )}
                      <td className="whitespace-nowrap px-3 py-2.5 font-mono font-semibold text-indigo-700">
                        <Link to={`/workspaces/${workspaceId}/defects/${d.id}`} className="hover:underline">
                          {d.defectKey}
                        </Link>
                        {d.archived && <Badge variant="outline" className="ml-1.5 text-[10px]">Archived</Badge>}
                      </td>
                      <td className="max-w-xs truncate px-3 py-2.5 font-medium text-slate-900">
                        <Link to={`/workspaces/${workspaceId}/defects/${d.id}`} className="hover:underline">
                          {d.title}
                        </Link>
                        <div className="text-[11px] font-normal text-slate-500">
                          {projectKeyMap.get(d.projectId) ?? ''}{d.module ? ` · ${d.module}` : ''}
                        </div>
                      </td>
                      <td className="whitespace-nowrap px-3 py-2.5">
                        <DefectStatusBadge status={d.status} />
                      </td>
                      <td className="whitespace-nowrap px-3 py-2.5">
                        <DefectSeverityBadge severity={d.severity} />
                      </td>
                      <td className="whitespace-nowrap px-3 py-2.5">
                        <DefectPriorityBadge priority={d.priority} />
                      </td>
                      <td className="whitespace-nowrap px-3 py-2.5 text-slate-600">
                        {d.environment ?? '—'} · <span className="font-mono">{d.foundInBuild}</span>
                      </td>
                      <td className="whitespace-nowrap px-3 py-2.5 text-slate-700">
                        {d.assigneeId ? memberNameMap.get(d.assigneeId) ?? 'Assigned' : 'Unassigned'}
                      </td>
                      <td className="whitespace-nowrap px-3 py-2.5 text-slate-700">
                        {d.qaOwnerId ? memberNameMap.get(d.qaOwnerId) ?? 'Assigned' : 'Unassigned'}
                      </td>
                      <td className="whitespace-nowrap px-3 py-2.5 text-right font-mono text-slate-600">
                        {d.reopenCount}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>

            <div className="flex flex-wrap items-center justify-between gap-2 border-t border-slate-100 px-4 py-3 text-xs text-slate-600">
              <span>
                Page {(defectsQuery.data?.page ?? 0) + 1} of {Math.max(1, defectsQuery.data?.totalPages ?? 1)} ·{' '}
                {defectsQuery.data?.totalElements ?? 0} total defects
              </span>
              <div className="flex items-center gap-2">
                <select
                  aria-label="Rows per page"
                  value={pageSize}
                  onChange={(e) => { setPageSize(Number(e.target.value)); setPage(0) }}
                  className="h-7 rounded border border-slate-200 bg-white px-2 text-xs"
                >
                  <option value={25}>25 / page</option>
                  <option value={50}>50 / page</option>
                  <option value={100}>100 / page</option>
                </select>
                <Button
                  type="button"
                  variant="outline"
                  size="sm"
                  disabled={defectsQuery.data?.first}
                  onClick={() => setPage((p) => Math.max(0, p - 1))}
                >
                  Previous
                </Button>
                <Button
                  type="button"
                  variant="outline"
                  size="sm"
                  disabled={defectsQuery.data?.last}
                  onClick={() => setPage((p) => p + 1)}
                >
                  Next
                </Button>
              </div>
            </div>
          </>
        )}
      </Card>

      {workspaceId && isCreateOpen && (
        <CreateDefectDialog
          open={isCreateOpen}
          onClose={() => setIsCreateOpen(false)}
          workspaceId={workspaceId}
          projects={projectsQuery.data?.content ?? []}
          defaultProjectId={projectId || undefined}
          onCreated={(id) => navigate(`/workspaces/${workspaceId}/defects/${id}`)}
        />
      )}
    </div>
  )
}
