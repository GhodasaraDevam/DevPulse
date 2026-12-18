import { useMemo, useState } from 'react'
import {
  CartesianGrid,
  Legend,
  Line,
  LineChart,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from 'recharts'
import { Badge } from '@/components/ui'
import { useSprintsQuery } from '@/features/sprints/hooks/use-sprints'
import { useBurndownQuery } from '../hooks/use-analytics.ts'
import { formatAnalyticsDate } from '../lib/analytics-presentation.ts'
import { MetricCard } from './metric-card.tsx'

export interface BurndownSectionProps {
  workspaceId: string
  projectId: string
}

export function BurndownSection({ workspaceId, projectId }: BurndownSectionProps) {
  const [selectedSprintId, setSelectedSprintId] = useState('')

  const sprintsQuery = useSprintsQuery(workspaceId, projectId, {
    page: 0,
    size: 50,
    sort: 'startDate,DESC',
  })
  const sprints = useMemo(() => sprintsQuery.data?.content ?? [], [sprintsQuery.data])

  const effectiveSprintId = useMemo(() => {
    if (!selectedSprintId) return ''
    return sprints.some((s) => s.id === selectedSprintId) ? selectedSprintId : ''
  }, [sprints, selectedSprintId])

  const burndownParams = useMemo(
    () => (effectiveSprintId ? { sprint_id: effectiveSprintId } : undefined),
    [effectiveSprintId],
  )

  const query = useBurndownQuery(workspaceId, projectId, burndownParams)
  const data = query.data
  const points = data?.points ?? []

  const sprintSelectId = `burndown-sprint-${projectId}`

  const controls = (
    <div className="flex w-full flex-col gap-1 sm:max-w-xs">
      <label htmlFor={sprintSelectId} className="text-[11px] font-medium text-slate-600">
        Sprint
      </label>
      <select
        id={sprintSelectId}
        value={effectiveSprintId}
        onChange={(e) => setSelectedSprintId(e.target.value)}
        className="h-8 rounded-md border border-slate-200 bg-white px-2.5 text-xs text-slate-900 shadow-2xs focus:border-indigo-500 focus:outline-none focus:ring-2 focus:ring-indigo-500/20"
      >
        <option value="">Auto (Active or latest sprint)</option>
        {sprints.map((sprint) => (
          <option key={sprint.id} value={sprint.id}>
            {sprint.name} ({sprint.status})
          </option>
        ))}
      </select>
    </div>
  )

  return (
    <MetricCard
      title="Sprint Burndown"
      description="Daily remaining vs. ideal issues over the sprint window (issue count)."
      badge={
        <div className="flex flex-wrap items-center gap-1.5">
          <Badge variant="brand">Unit: Issue Count</Badge>
          {data?.has_incomplete_history && (
            <Badge variant="warning">Incomplete History</Badge>
          )}
        </div>
      }
      controls={controls}
      isLoading={query.isLoading}
      isError={query.isError}
      error={query.error}
      errorContext="burndown"
      onRetry={() => void query.refetch()}
      isEmpty={!query.isLoading && !query.isError && points.length === 0}
      emptyTitle="No burndown points available"
      emptyDescription="This sprint does not have valid start and end dates or recorded daily points yet."
      limitations={data?.limitations}
    >
      {data && (
        <>
          <div className="flex flex-wrap items-center justify-between gap-2 rounded-md border border-slate-200/80 bg-slate-50/70 px-3 py-2 text-xs">
            <div className="flex flex-wrap items-center gap-2">
              <span className="font-semibold text-slate-900">
                {data.sprint_name || 'Unnamed Sprint'}
              </span>
              {data.sprint_status && <Badge variant="outline">{data.sprint_status}</Badge>}
            </div>
            <span className="text-slate-500">
              {formatAnalyticsDate(data.start_date)} – {formatAnalyticsDate(data.end_date)}
            </span>
          </div>

          <div className="h-[260px] w-full min-w-0" aria-label="Sprint burndown line chart">
            <ResponsiveContainer width="100%" height="100%">
              <LineChart data={points} margin={{ top: 8, right: 8, left: -12, bottom: 4 }}>
                <CartesianGrid strokeDasharray="3 3" stroke="#e2e8f0" />
                <XAxis
                  dataKey="date"
                  tick={{ fontSize: 11, fill: '#475569' }}
                  tickFormatter={(d: string) => d.slice(5)}
                />
                <YAxis allowDecimals={false} tick={{ fontSize: 11, fill: '#475569' }} />
                <Tooltip />
                <Legend wrapperStyle={{ fontSize: 12 }} />
                <Line
                  type="monotone"
                  dataKey="ideal_remaining"
                  name="Ideal Remaining"
                  stroke="#94a3b8"
                  strokeDasharray="5 5"
                  dot={false}
                />
                <Line
                  type="monotone"
                  dataKey="actual_remaining"
                  name="Actual Remaining"
                  stroke="#4f46e5"
                  strokeWidth={2}
                  connectNulls={false}
                  dot={{ r: 3 }}
                />
              </LineChart>
            </ResponsiveContainer>
          </div>
        </>
      )}
    </MetricCard>
  )
}
