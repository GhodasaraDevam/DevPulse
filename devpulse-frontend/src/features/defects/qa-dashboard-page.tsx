import { useMemo, useState } from 'react'
import { AlertCircle, RefreshCw } from 'lucide-react'
import {
  Bar,
  BarChart,
  CartesianGrid,
  Legend,
  Line,
  LineChart,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from 'recharts'
import { PageHeader } from '@/components/shared/page-header'
import { Button, Card, CardContent, CardHeader, CardTitle, LoadingState } from '@/components/ui'
import { useProjectsQuery } from '@/features/projects/hooks/use-projects'
import { useActiveWorkspace } from '@/features/workspace/hooks/use-active-workspace'
import { useWorkspaceMembersQuery } from '@/features/workspace/hooks/use-workspaces'
import { normalizeApiError } from '@/lib/api-error'
import { useQaSummaryQuery, useQaTrendsQuery, useQaWorkloadQuery } from './hooks/use-qa-analytics'

export function QaDashboardPage() {
  const { workspaceId } = useActiveWorkspace()
  const projectsQuery = useProjectsQuery(workspaceId ?? undefined, { page: 0, size: 100 })
  const membersQuery = useWorkspaceMembersQuery(workspaceId ?? undefined, Boolean(workspaceId))

  const [projectId, setProjectId] = useState('')
  const [startDate, setStartDate] = useState('')
  const [endDate, setEndDate] = useState('')

  const summaryQuery = useQaSummaryQuery(workspaceId ?? undefined, projectId || undefined)
  const trendsQuery = useQaTrendsQuery(workspaceId ?? undefined, {
    projectId: projectId || undefined,
    startDate: startDate || undefined,
    endDate: endDate || undefined,
  })
  const workloadQuery = useQaWorkloadQuery(workspaceId ?? undefined, projectId || undefined)

  const memberNameMap = useMemo(() => {
    const map = new Map<string, string>()
    membersQuery.data?.forEach((m) => map.set(m.userId, m.fullName))
    return map
  }, [membersQuery.data])

  const summary = summaryQuery.data
  const statusData = useMemo(
    () => Object.entries(summary?.by_status ?? {}).map(([name, count]) => ({ name, count })),
    [summary?.by_status],
  )
  const severityData = useMemo(
    () => Object.entries(summary?.by_severity ?? {}).map(([name, count]) => ({ name, count })),
    [summary?.by_severity],
  )
  const priorityData = useMemo(
    () => Object.entries(summary?.by_priority ?? {}).map(([name, count]) => ({ name, count })),
    [summary?.by_priority],
  )
  const agingData = useMemo(
    () => Object.entries(summary?.aging_buckets ?? {}).map(([bucket, count]) => ({ bucket, count })),
    [summary?.aging_buckets],
  )

  const handleRefresh = () => {
    void summaryQuery.refetch()
    void trendsQuery.refetch()
    void workloadQuery.refetch()
  }

  return (
    <div className="space-y-4">
      <PageHeader
        title="QA Defect Dashboard"
        description="Live defect quality metrics powered by the DevPulse analytics projection."
        actions={
          <Button type="button" variant="outline" size="sm" onClick={handleRefresh}>
            <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
            Refresh
          </Button>
        }
      />

      <Card>
        <CardContent className="flex flex-wrap items-center gap-3 pt-4 text-xs">
          <select
            aria-label="Filter dashboard by project"
            value={projectId}
            onChange={(e) => setProjectId(e.target.value)}
            className="h-8 rounded-md border border-slate-200 bg-white px-2 text-xs text-slate-700"
          >
            <option value="">All projects</option>
            {projectsQuery.data?.content.map((p) => (
              <option key={p.id} value={p.id}>{p.projectKey} — {p.name}</option>
            ))}
          </select>
          <label className="flex items-center gap-1.5 text-slate-600">
            From
            <input
              type="date"
              value={startDate}
              onChange={(e) => setStartDate(e.target.value)}
              className="h-8 rounded border border-slate-200 bg-white px-2 text-xs"
            />
          </label>
          <label className="flex items-center gap-1.5 text-slate-600">
            To
            <input
              type="date"
              value={endDate}
              onChange={(e) => setEndDate(e.target.value)}
              className="h-8 rounded border border-slate-200 bg-white px-2 text-xs"
            />
          </label>
        </CardContent>
      </Card>

      {summaryQuery.isLoading ? (
        <div className="p-8"><LoadingState label="Loading QA metrics..." /></div>
      ) : summaryQuery.isError ? (
        <Card>
          <CardContent className="flex flex-col items-center gap-3 py-8 text-center">
            <AlertCircle className="h-6 w-6 text-rose-500" aria-hidden="true" />
            <p className="text-sm text-slate-700">{normalizeApiError(summaryQuery.error).message}</p>
            <Button type="button" variant="outline" size="sm" onClick={handleRefresh}>Retry</Button>
          </CardContent>
        </Card>
      ) : summary ? (
        <>
          {/* KPI Strip */}
          <div className="grid grid-cols-2 gap-3 lg:grid-cols-6">
            <KpiCard label="Total Defects" value={summary.total_defects} />
            <KpiCard label="Open Defects" value={summary.open_defects} />
            <KpiCard label="Resolved / Closed" value={summary.resolved_or_closed_defects} />
            <KpiCard label="Verification Backlog" value={summary.verification_backlog_count} />
            <KpiCard label="Pending QA Review" value={summary.pending_qa_review_count} />
            <KpiCard
              label="Reopen Rate"
              value={`${(summary.reopen_rate * 100).toFixed(1)}%`}
              subtitle={`${summary.reopened_defects_count} defects (${summary.total_reopen_events} reopens)`}
            />
          </div>

          <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
            <Card>
              <CardHeader><CardTitle className="text-sm">Defects by Status</CardTitle></CardHeader>
              <CardContent className="h-64">
                <ResponsiveContainer width="100%" height="100%">
                  <BarChart data={statusData}>
                    <CartesianGrid strokeDasharray="3 3" />
                    <XAxis dataKey="name" tick={{ fontSize: 10 }} />
                    <YAxis allowDecimals={false} />
                    <Tooltip />
                    <Bar dataKey="count" fill="#4f46e5" />
                  </BarChart>
                </ResponsiveContainer>
              </CardContent>
            </Card>

            <Card>
              <CardHeader><CardTitle className="text-sm">Open Defect Aging</CardTitle></CardHeader>
              <CardContent className="h-64">
                <ResponsiveContainer width="100%" height="100%">
                  <BarChart data={agingData}>
                    <CartesianGrid strokeDasharray="3 3" />
                    <XAxis dataKey="bucket" />
                    <YAxis allowDecimals={false} />
                    <Tooltip />
                    <Bar dataKey="count" fill="#d97706" />
                  </BarChart>
                </ResponsiveContainer>
              </CardContent>
            </Card>

            <Card>
              <CardHeader><CardTitle className="text-sm">Severity Distribution</CardTitle></CardHeader>
              <CardContent className="h-56">
                <ResponsiveContainer width="100%" height="100%">
                  <BarChart data={severityData}>
                    <CartesianGrid strokeDasharray="3 3" />
                    <XAxis dataKey="name" />
                    <YAxis allowDecimals={false} />
                    <Tooltip />
                    <Bar dataKey="count" fill="#e11d48" />
                  </BarChart>
                </ResponsiveContainer>
              </CardContent>
            </Card>

            <Card>
              <CardHeader><CardTitle className="text-sm">Priority Distribution</CardTitle></CardHeader>
              <CardContent className="h-56">
                <ResponsiveContainer width="100%" height="100%">
                  <BarChart data={priorityData}>
                    <CartesianGrid strokeDasharray="3 3" />
                    <XAxis dataKey="name" />
                    <YAxis allowDecimals={false} />
                    <Tooltip />
                    <Bar dataKey="count" fill="#0891b2" />
                  </BarChart>
                </ResponsiveContainer>
              </CardContent>
            </Card>
          </div>

          <Card>
            <CardHeader>
              <CardTitle className="text-sm">
                Daily Defect Trends{' '}
                {summary.resolution_time.average_hours !== null && (
                  <span className="ml-2 text-xs font-normal text-slate-500">
                    (Avg resolution: {summary.resolution_time.average_hours}h · Median: {summary.resolution_time.median_hours}h)
                  </span>
                )}
              </CardTitle>
            </CardHeader>
            <CardContent className="h-64">
              {trendsQuery.isLoading ? (
                <LoadingState label="Loading trends..." />
              ) : trendsQuery.isError ? (
                <p className="text-xs text-rose-600">{normalizeApiError(trendsQuery.error).message}</p>
              ) : (
                <ResponsiveContainer width="100%" height="100%">
                  <LineChart data={trendsQuery.data?.points ?? []}>
                    <CartesianGrid strokeDasharray="3 3" />
                    <XAxis dataKey="date" tick={{ fontSize: 10 }} />
                    <YAxis allowDecimals={false} />
                    <Tooltip />
                    <Legend />
                    <Line type="monotone" dataKey="created_count" name="Created" stroke="#e11d48" />
                    <Line type="monotone" dataKey="resolved_count" name="Resolved" stroke="#4f46e5" />
                    <Line type="monotone" dataKey="closed_count" name="Closed" stroke="#16a34a" />
                  </LineChart>
                </ResponsiveContainer>
              )}
            </CardContent>
          </Card>

          <Card>
            <CardHeader>
              <CardTitle className="text-sm">
                QA Owner Workload
                {workloadQuery.data && (
                  <span className="ml-2 text-xs font-normal text-slate-500">
                    (Unassigned QA: {workloadQuery.data.unassigned_qa_count})
                  </span>
                )}
              </CardTitle>
            </CardHeader>
            <CardContent>
              {workloadQuery.isLoading ? (
                <LoadingState label="Loading workload..." />
              ) : workloadQuery.isError ? (
                <p className="text-xs text-rose-600">{normalizeApiError(workloadQuery.error).message}</p>
              ) : (
                <div className="overflow-x-auto">
                  <table className="min-w-full divide-y divide-slate-200 text-left text-xs">
                    <thead className="bg-slate-50 text-[11px] font-semibold tracking-wider text-slate-500 uppercase">
                      <tr>
                        <th className="px-3 py-2">QA Owner</th>
                        <th className="px-3 py-2 text-right">Total</th>
                        <th className="px-3 py-2 text-right">Open</th>
                        <th className="px-3 py-2 text-right">Pending Review</th>
                        <th className="px-3 py-2 text-right">Awaiting Verify</th>
                      </tr>
                    </thead>
                    <tbody className="divide-y divide-slate-100">
                      {(workloadQuery.data?.members ?? []).map((row) => (
                        <tr key={row.qa_owner_id ?? 'unassigned'}>
                          <td className="px-3 py-2 font-medium text-slate-800">
                            {row.qa_owner_id ? memberNameMap.get(row.qa_owner_id) ?? row.qa_owner_id.slice(0, 8) : 'Unassigned'}
                          </td>
                          <td className="px-3 py-2 text-right font-mono">{row.total_defects}</td>
                          <td className="px-3 py-2 text-right font-mono">{row.open_defects}</td>
                          <td className="px-3 py-2 text-right font-mono">{row.pending_qa_review}</td>
                          <td className="px-3 py-2 text-right font-mono font-semibold text-indigo-700">
                            {row.awaiting_verification}
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              )}
            </CardContent>
          </Card>
        </>
      ) : null}
    </div>
  )
}

function KpiCard({ label, value, subtitle }: { label: string; value: string | number; subtitle?: string }) {
  return (
    <Card>
      <CardContent className="p-3.5">
        <p className="text-[11px] font-medium text-slate-500">{label}</p>
        <p className="mt-1 text-xl font-semibold text-slate-900">{value}</p>
        {subtitle && <p className="mt-0.5 text-[10px] text-slate-500">{subtitle}</p>}
      </CardContent>
    </Card>
  )
}
