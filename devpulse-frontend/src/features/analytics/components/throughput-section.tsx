import { useMemo, useState } from 'react'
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
import { useThroughputQuery, isValidAnalyticsDateRange } from '../hooks/use-analytics.ts'
import { DateRangeFilter } from './date-range-filter.tsx'
import { MetricCard } from './metric-card.tsx'

export interface ThroughputSectionProps {
  workspaceId: string
  projectId: string
}

export function ThroughputSection({ workspaceId, projectId }: ThroughputSectionProps) {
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

  const query = useThroughputQuery(workspaceId, projectId, params)
  const data = query.data
  const daily = data?.daily ?? []

  return (
    <MetricCard
      title="Throughput"
      description="Daily completed issues (defaults to the last 30 days when no dates are selected)."
      controls={
        <DateRangeFilter
          idPrefix={`throughput-${projectId}`}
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
      isEmpty={isRangeValid && !query.isLoading && !query.isError && daily.length === 0}
      emptyTitle="No throughput data"
      emptyDescription="No daily throughput points were returned for the selected range."
      limitations={data?.limitations}
    >
      {data && (
        <>
          <div className="flex flex-wrap items-center justify-between gap-2 rounded-md border border-slate-200/80 bg-slate-50/70 px-3 py-2.5">
            <div>
              <p className="text-[11px] font-medium text-slate-500">Total Completed</p>
              <p className="text-lg font-semibold text-slate-900">
                {data.total_completed} <span className="text-xs font-normal text-slate-500">issues</span>
              </p>
            </div>
            <p className="text-xs text-slate-500">
              {data.start_date} – {data.end_date}
            </p>
          </div>

          <div className="h-[260px] w-full min-w-0" aria-label="Daily throughput bar chart">
            <ResponsiveContainer width="100%" height="100%">
              <BarChart data={daily} margin={{ top: 8, right: 8, left: -12, bottom: 4 }}>
                <CartesianGrid strokeDasharray="3 3" stroke="#e2e8f0" />
                <XAxis
                  dataKey="date"
                  tick={{ fontSize: 11, fill: '#475569' }}
                  tickFormatter={(d: string) => d.slice(5)}
                />
                <YAxis allowDecimals={false} tick={{ fontSize: 11, fill: '#475569' }} />
                <Tooltip />
                <Legend wrapperStyle={{ fontSize: 12 }} />
                <Bar dataKey="completed_count" name="Completed Issues" fill="#4f46e5" radius={[3, 3, 0, 0]} />
              </BarChart>
            </ResponsiveContainer>
          </div>
        </>
      )}
    </MetricCard>
  )
}
