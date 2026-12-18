import { useMemo, useState } from 'react'
import {
  Bar,
  BarChart,
  CartesianGrid,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from 'recharts'
import { Badge } from '@/components/ui'
import { isValidAnalyticsDateRange, useCycleTimeQuery } from '../hooks/use-analytics.ts'
import { formatAnalyticsDate, formatHours } from '../lib/analytics-presentation.ts'
import { DateRangeFilter } from './date-range-filter.tsx'
import { MetricCard } from './metric-card.tsx'

export interface CycleTimeSectionProps {
  workspaceId: string
  projectId: string
}

export function CycleTimeSection({ workspaceId, projectId }: CycleTimeSectionProps) {
  const [startDate, setStartDate] = useState('')
  const [endDate, setEndDate] = useState('')

  const params = useMemo(
    () => ({
      ...(startDate ? { start_date: startDate } : {}),
      ...(endDate ? { end_date: endDate } : {}),
    }),
    [startDate, endDate],
  )

  const isRangeValid = isValidAnalyticsDateRange(params)
  const validationError = isRangeValid ? null : 'End date must be on or after start date.'

  const query = useCycleTimeQuery(workspaceId, projectId, params)
  const data = query.data
  const issues = data?.issues ?? []

  const summaryChartData =
    data && data.completed_cycles_count > 0
      ? [
          { metric: 'Min', hours: data.min_hours },
          { metric: 'Median', hours: data.median_hours },
          { metric: 'Average', hours: data.average_hours },
          { metric: 'P90', hours: data.p90_hours },
          { metric: 'Max', hours: data.max_hours },
        ].filter((item): item is { metric: string; hours: number } => item.hours !== null)
      : []

  return (
    <MetricCard
      title="Cycle Time"
      description="Elapsed hours from IN_PROGRESS to DONE status transitions."
      badge={
        data ? (
          <Badge variant="default">
            {data.completed_cycles_count} completed cycle{data.completed_cycles_count === 1 ? '' : 's'}
          </Badge>
        ) : undefined
      }
      controls={
        <DateRangeFilter
          idPrefix={`cycle-time-${projectId}`}
          startDate={startDate}
          endDate={endDate}
          onStartDateChange={setStartDate}
          onEndDateChange={setEndDate}
          onClear={() => {
            setStartDate('')
            setEndDate('')
          }}
          validationError={validationError}
        />
      }
      isLoading={isRangeValid && query.isLoading}
      isError={isRangeValid && query.isError}
      error={query.error}
      errorContext="project"
      onRetry={() => void query.refetch()}
      isEmpty={
        isRangeValid &&
        !query.isLoading &&
        !query.isError &&
        data !== undefined &&
        data.completed_cycles_count === 0 &&
        data.excluded_incomplete_count === 0
      }
      emptyTitle="No completed cycle-time data"
      emptyDescription="No issues have transitioned from IN_PROGRESS to DONE in the selected range."
      limitations={data?.limitations}
    >
      {data && (
        <>
          <div className="grid grid-cols-2 gap-2.5 sm:grid-cols-3 lg:grid-cols-5">
            <div className="rounded-md border border-slate-200/80 bg-slate-50/70 px-3 py-2">
              <p className="text-[11px] font-medium text-slate-500">Average</p>
              <p className="mt-0.5 text-sm font-semibold text-slate-900">{formatHours(data.average_hours)}</p>
            </div>
            <div className="rounded-md border border-slate-200/80 bg-slate-50/70 px-3 py-2">
              <p className="text-[11px] font-medium text-slate-500">Median</p>
              <p className="mt-0.5 text-sm font-semibold text-slate-900">{formatHours(data.median_hours)}</p>
            </div>
            <div className="rounded-md border border-slate-200/80 bg-slate-50/70 px-3 py-2">
              <p className="text-[11px] font-medium text-slate-500">P90</p>
              <p className="mt-0.5 text-sm font-semibold text-slate-900">{formatHours(data.p90_hours)}</p>
            </div>
            <div className="rounded-md border border-slate-200/80 bg-slate-50/70 px-3 py-2">
              <p className="text-[11px] font-medium text-slate-500">Min</p>
              <p className="mt-0.5 text-sm font-semibold text-slate-900">{formatHours(data.min_hours)}</p>
            </div>
            <div className="rounded-md border border-slate-200/80 bg-slate-50/70 px-3 py-2">
              <p className="text-[11px] font-medium text-slate-500">Max</p>
              <p className="mt-0.5 text-sm font-semibold text-slate-900">{formatHours(data.max_hours)}</p>
            </div>
          </div>

          {data.excluded_incomplete_count > 0 && (
            <p className="text-xs text-slate-600">
              Excluded incomplete transitions:{' '}
              <span className="font-semibold text-slate-900">{data.excluded_incomplete_count}</span>{' '}
              issue(s) reached DONE without an IN_PROGRESS transition.
            </p>
          )}

          {summaryChartData.length > 0 && (
            <div className="h-[220px] w-full min-w-0" aria-label="Cycle time distribution summary chart">
              <ResponsiveContainer width="100%" height="100%">
                <BarChart data={summaryChartData} margin={{ top: 8, right: 8, left: -12, bottom: 4 }}>
                  <CartesianGrid strokeDasharray="3 3" stroke="#e2e8f0" />
                  <XAxis dataKey="metric" tick={{ fontSize: 11, fill: '#475569' }} />
                  <YAxis tick={{ fontSize: 11, fill: '#475569' }} unit="h" />
                  <Tooltip formatter={(val) => [`${val}h`, 'Duration']} />
                  <Bar dataKey="hours" name="Hours" fill="#4f46e5" radius={[3, 3, 0, 0]} />
                </BarChart>
              </ResponsiveContainer>
            </div>
          )}

          {issues.length > 0 && (
            <div className="max-h-56 overflow-auto">
              <table className="w-full text-left text-xs">
                <thead>
                  <tr className="border-b border-slate-200 text-[11px] font-medium text-slate-500">
                    <th className="py-2 pr-3">Issue</th>
                    <th className="py-2 pr-3">Started</th>
                    <th className="py-2 pr-3">Completed</th>
                    <th className="py-2 text-right">Cycle Time</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100">
                  {issues.map((item) => (
                    <tr key={`${item.issue_id}-${item.completed_at}`} className="text-slate-700">
                      <td className="py-2 pr-3">
                        <span className="font-medium text-slate-900">
                          {item.issue_key ?? item.issue_id}
                        </span>
                        {item.title && (
                          <span className="ml-1.5 text-slate-500">{item.title}</span>
                        )}
                      </td>
                      <td className="py-2 pr-3 whitespace-nowrap text-slate-500">
                        {formatAnalyticsDate(item.started_at)}
                      </td>
                      <td className="py-2 pr-3 whitespace-nowrap text-slate-500">
                        {formatAnalyticsDate(item.completed_at)}
                      </td>
                      <td className="py-2 text-right font-medium tabular-nums text-slate-900">
                        {formatHours(item.cycle_time_hours)}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </>
      )}
    </MetricCard>
  )
}
