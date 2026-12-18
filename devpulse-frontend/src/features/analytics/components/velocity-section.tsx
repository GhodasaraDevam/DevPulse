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
import { useVelocityQuery } from '../hooks/use-analytics.ts'
import { formatAnalyticsDate, formatPercentage } from '../lib/analytics-presentation.ts'
import { MetricCard } from './metric-card.tsx'

export interface VelocitySectionProps {
  workspaceId: string
  projectId: string
}

export function VelocitySection({ workspaceId, projectId }: VelocitySectionProps) {
  const query = useVelocityQuery(workspaceId, projectId)
  const data = query.data
  const sprints = data?.sprints ?? []

  const chartData = sprints.map((sprint) => ({
    name: sprint.sprint_name || 'Unnamed Sprint',
    completed: sprint.completed_issues,
    incomplete: sprint.incomplete_issues,
    cancelled: sprint.cancelled_issues,
  }))

  return (
    <MetricCard
      title="Sprint Velocity"
      description="Completed vs. incomplete issues per sprint (measured in issue count, not story points)."
      badge={<Badge variant="brand">Unit: Issue Count</Badge>}
      isLoading={query.isLoading}
      isError={query.isError}
      error={query.error}
      errorContext="project"
      onRetry={() => void query.refetch()}
      isEmpty={!query.isLoading && !query.isError && sprints.length === 0}
      emptyTitle="No sprint velocity data"
      emptyDescription="No sprints have been recorded for this project in analytics yet."
      limitations={data?.limitations}
    >
      {data && (
        <>
          <div className="grid grid-cols-2 gap-3">
            <div className="rounded-md border border-slate-200/80 bg-slate-50/70 px-3 py-2.5">
              <p className="text-[11px] font-medium text-slate-500">Average Velocity</p>
              <p className="mt-0.5 text-lg font-semibold text-slate-900">
                {data.average_velocity} <span className="text-xs font-normal text-slate-500">issues / sprint</span>
              </p>
            </div>
            <div className="rounded-md border border-slate-200/80 bg-slate-50/70 px-3 py-2.5">
              <p className="text-[11px] font-medium text-slate-500">Completed Sprints</p>
              <p className="mt-0.5 text-lg font-semibold text-slate-900">
                {data.completed_sprint_count}
              </p>
            </div>
          </div>

          <div className="h-[260px] w-full min-w-0" aria-label="Sprint velocity bar chart">
            <ResponsiveContainer width="100%" height="100%">
              <BarChart data={chartData} margin={{ top: 8, right: 8, left: -12, bottom: 4 }}>
                <CartesianGrid strokeDasharray="3 3" stroke="#e2e8f0" />
                <XAxis
                  dataKey="name"
                  tick={{ fontSize: 11, fill: '#475569' }}
                  interval={0}
                  tickFormatter={(v: string) => (v.length > 14 ? `${v.slice(0, 13)}…` : v)}
                />
                <YAxis allowDecimals={false} tick={{ fontSize: 11, fill: '#475569' }} />
                <Tooltip />
                <Legend wrapperStyle={{ fontSize: 12 }} />
                <Bar dataKey="completed" name="Completed Issues" fill="#4f46e5" radius={[3, 3, 0, 0]} />
                <Bar dataKey="incomplete" name="Incomplete Issues" fill="#94a3b8" radius={[3, 3, 0, 0]} />
                <Bar dataKey="cancelled" name="Cancelled Issues" fill="#cbd5e1" radius={[3, 3, 0, 0]} />
              </BarChart>
            </ResponsiveContainer>
          </div>

          <div className="overflow-x-auto">
            <table className="w-full text-left text-xs">
              <thead>
                <tr className="border-b border-slate-200 text-[11px] font-medium text-slate-500">
                  <th className="py-2 pr-3">Sprint</th>
                  <th className="py-2 pr-3">Status</th>
                  <th className="py-2 pr-3">Dates</th>
                  <th className="py-2 pr-3 text-right">Done / Total</th>
                  <th className="py-2 text-right">Rate</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {sprints.map((sprint) => (
                  <tr key={sprint.sprint_id} className="text-slate-700">
                    <td className="py-2 pr-3 font-medium text-slate-900">
                      {sprint.sprint_name || 'Unnamed Sprint'}
                    </td>
                    <td className="py-2 pr-3">
                      <Badge variant="outline">{sprint.status ?? 'UNKNOWN'}</Badge>
                    </td>
                    <td className="py-2 pr-3 whitespace-nowrap text-slate-500">
                      {formatAnalyticsDate(sprint.start_date)} – {formatAnalyticsDate(sprint.end_date)}
                    </td>
                    <td className="py-2 pr-3 text-right tabular-nums">
                      {sprint.completed_issues} / {sprint.total_assigned_issues}
                    </td>
                    <td className="py-2 text-right font-medium tabular-nums">
                      {formatPercentage(sprint.completion_rate)}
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
