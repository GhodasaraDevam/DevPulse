import {
  Bar,
  BarChart,
  CartesianGrid,
  Legend,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from 'recharts'
import { Badge } from '@/components/ui'
import type { WorkspaceMemberResponse } from '@/types/workspace'
import { useWorkloadQuery } from '../hooks/use-analytics.ts'
import { buildWorkloadChartData } from '../lib/analytics-presentation.ts'
import { MetricCard } from './metric-card.tsx'

export interface WorkloadSectionProps {
  workspaceId: string
  projectId: string
  memberMap: ReadonlyMap<string, WorkspaceMemberResponse>
}

export function WorkloadSection({ workspaceId, projectId, memberMap }: WorkloadSectionProps) {
  const query = useWorkloadQuery(workspaceId, projectId)
  const data = query.data
  const chartRows = data ? buildWorkloadChartData(data, memberMap) : []

  return (
    <MetricCard
      title="Team Workload"
      description="Open and total issues grouped by assignee, with status and priority breakdowns."
      badge={
        data ? (
          <Badge variant="default">
            {data.total_issues} total issue{data.total_issues === 1 ? '' : 's'}
          </Badge>
        ) : undefined
      }
      isLoading={query.isLoading}
      isError={query.isError}
      error={query.error}
      errorContext="project"
      onRetry={() => void query.refetch()}
      isEmpty={!query.isLoading && !query.isError && chartRows.length === 0}
      emptyTitle="No workload data"
      emptyDescription="No issues have been recorded for this project in analytics yet."
      limitations={data?.limitations}
    >
      {data && (
        <>
          <div className="h-[260px] w-full min-w-0" aria-label="Team workload stacked bar chart">
            <ResponsiveContainer width="100%" height="100%">
              <BarChart data={chartRows} margin={{ top: 8, right: 8, left: -12, bottom: 4 }}>
                <CartesianGrid strokeDasharray="3 3" stroke="#e2e8f0" />
                <XAxis
                  dataKey="assigneeLabel"
                  tick={{ fontSize: 11, fill: '#475569' }}
                  interval={0}
                  tickFormatter={(v: string) => (v.length > 14 ? `${v.slice(0, 13)}…` : v)}
                />
                <YAxis allowDecimals={false} tick={{ fontSize: 11, fill: '#475569' }} />
                <Tooltip />
                <Legend wrapperStyle={{ fontSize: 12 }} />
                <Bar dataKey="openIssues" name="Open Issues" stackId="workload" fill="#4f46e5" />
                <Bar
                  dataKey="closedIssues"
                  name="Done / Cancelled"
                  stackId="workload"
                  fill="#cbd5e1"
                  radius={[3, 3, 0, 0]}
                />
              </BarChart>
            </ResponsiveContainer>
          </div>

          <div className="overflow-x-auto">
            <table className="w-full text-left text-xs">
              <thead>
                <tr className="border-b border-slate-200 text-[11px] font-medium text-slate-500">
                  <th className="py-2 pr-3">Assignee</th>
                  <th className="py-2 pr-3 text-right">Open / Total</th>
                  <th className="py-2 pr-3">By Status</th>
                  <th className="py-2">By Priority</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {chartRows.map((row) => (
                  <tr key={row.key} className="align-top text-slate-700">
                    <td className="py-2 pr-3 font-medium text-slate-900">{row.assigneeLabel}</td>
                    <td className="py-2 pr-3 whitespace-nowrap text-right tabular-nums">
                      {row.openIssues} / {row.totalIssues}
                    </td>
                    <td className="py-2 pr-3">
                      <div className="flex flex-wrap gap-1">
                        {Object.entries(row.byStatus).map(([statusKey, count]) => (
                          <Badge key={statusKey} variant="outline">
                            {statusKey}: {count}
                          </Badge>
                        ))}
                      </div>
                    </td>
                    <td className="py-2">
                      <div className="flex flex-wrap gap-1">
                        {Object.entries(row.byPriority).map(([prioKey, count]) => (
                          <Badge key={prioKey} variant="default">
                            {prioKey}: {count}
                          </Badge>
                        ))}
                      </div>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </>
      )}
    </MetricCard>
  )
}
