import { useMemo, useState } from 'react'
import { Badge, Button } from '@/components/ui'
import type { WorkspaceMemberResponse } from '@/types/workspace'
import { isValidBottleneckParams, useBottlenecksQuery } from '../hooks/use-analytics.ts'
import { formatHours, parseBottleneckThresholds } from '../lib/analytics-presentation.ts'
import { resolveAssigneeDisplayName } from '../lib/member-lookup.ts'
import { MetricCard } from './metric-card.tsx'

export interface BottlenecksSectionProps {
  workspaceId: string
  projectId: string
  memberMap: ReadonlyMap<string, WorkspaceMemberResponse>
}

export function BottlenecksSection({ workspaceId, projectId, memberMap }: BottlenecksSectionProps) {
  const [inProgressHours, setInProgressHours] = useState('')
  const [inReviewHours, setInReviewHours] = useState('')
  const [todoHours, setTodoHours] = useState('')
  const [defaultHours, setDefaultHours] = useState('')

  const parsed = useMemo(
    () =>
      parseBottleneckThresholds({
        inProgressHours,
        inReviewHours,
        todoHours,
        defaultHours,
      }),
    [inProgressHours, inReviewHours, todoHours, defaultHours],
  )

  const areParamsValid = parsed.error === null && isValidBottleneckParams(parsed.params)
  const query = useBottlenecksQuery(workspaceId, projectId, parsed.params)
  const data = query.data
  const items = data?.bottlenecks ?? []

  const hasCustomThresholds = Boolean(inProgressHours || inReviewHours || todoHours || defaultHours)

  const controls = (
    <div className="flex w-full flex-col gap-2">
      <div className="grid grid-cols-2 gap-2 sm:grid-cols-4">
        <div className="flex flex-col gap-1">
          <label
            htmlFor={`bn-in-progress-${projectId}`}
            className="text-[11px] font-medium text-slate-600"
          >
            In Progress (h)
          </label>
          <input
            id={`bn-in-progress-${projectId}`}
            type="number"
            min="1"
            step="any"
            placeholder="48"
            value={inProgressHours}
            onChange={(e) => setInProgressHours(e.target.value)}
            className="h-8 rounded-md border border-slate-200 bg-white px-2 text-xs text-slate-900 shadow-2xs focus:border-indigo-500 focus:outline-none focus:ring-2 focus:ring-indigo-500/20"
          />
        </div>
        <div className="flex flex-col gap-1">
          <label
            htmlFor={`bn-in-review-${projectId}`}
            className="text-[11px] font-medium text-slate-600"
          >
            In Review (h)
          </label>
          <input
            id={`bn-in-review-${projectId}`}
            type="number"
            min="1"
            step="any"
            placeholder="24"
            value={inReviewHours}
            onChange={(e) => setInReviewHours(e.target.value)}
            className="h-8 rounded-md border border-slate-200 bg-white px-2 text-xs text-slate-900 shadow-2xs focus:border-indigo-500 focus:outline-none focus:ring-2 focus:ring-indigo-500/20"
          />
        </div>
        <div className="flex flex-col gap-1">
          <label
            htmlFor={`bn-todo-${projectId}`}
            className="text-[11px] font-medium text-slate-600"
          >
            To Do (h)
          </label>
          <input
            id={`bn-todo-${projectId}`}
            type="number"
            min="1"
            step="any"
            placeholder="72"
            value={todoHours}
            onChange={(e) => setTodoHours(e.target.value)}
            className="h-8 rounded-md border border-slate-200 bg-white px-2 text-xs text-slate-900 shadow-2xs focus:border-indigo-500 focus:outline-none focus:ring-2 focus:ring-indigo-500/20"
          />
        </div>
        <div className="flex flex-col gap-1">
          <label
            htmlFor={`bn-default-${projectId}`}
            className="text-[11px] font-medium text-slate-600"
          >
            Default (h)
          </label>
          <input
            id={`bn-default-${projectId}`}
            type="number"
            min="1"
            step="any"
            placeholder="48"
            value={defaultHours}
            onChange={(e) => setDefaultHours(e.target.value)}
            className="h-8 rounded-md border border-slate-200 bg-white px-2 text-xs text-slate-900 shadow-2xs focus:border-indigo-500 focus:outline-none focus:ring-2 focus:ring-indigo-500/20"
          />
        </div>
      </div>
      <div className="flex flex-wrap items-center justify-between gap-2">
        <p className="text-[11px] text-slate-500">
          Defaults: IN_PROGRESS 48h, IN_REVIEW 24h, TODO 72h, other non-terminal statuses 48h.
        </p>
        {hasCustomThresholds && (
          <Button
            type="button"
            size="sm"
            variant="ghost"
            className="h-7"
            onClick={() => {
              setInProgressHours('')
              setInReviewHours('')
              setTodoHours('')
              setDefaultHours('')
            }}
          >
            Reset thresholds
          </Button>
        )}
      </div>
      {parsed.error && (
        <p role="alert" className="text-xs font-medium text-rose-600">
          {parsed.error}
        </p>
      )}
    </div>
  )

  return (
    <MetricCard
      title="Bottlenecks"
      description="Non-terminal issues exceeding configured status-duration thresholds."
      badge={
        data ? (
          <Badge variant={data.flagged_count > 0 ? 'warning' : 'success'}>
            {data.flagged_count} flagged
          </Badge>
        ) : undefined
      }
      controls={controls}
      isLoading={areParamsValid && query.isLoading}
      isError={areParamsValid && query.isError}
      error={query.error}
      errorContext="project"
      onRetry={() => void query.refetch()}
      isEmpty={areParamsValid && !query.isLoading && !query.isError && items.length === 0}
      emptyTitle="No bottlenecks detected"
      emptyDescription="No non-terminal issues currently exceed the configured status thresholds."
      limitations={data?.limitations}
    >
      {data && (
        <>
          <div className="grid grid-cols-3 gap-2.5">
            <div className="rounded-md border border-slate-200/80 bg-slate-50/70 px-3 py-2">
              <p className="text-[11px] font-medium text-slate-500">Flagged</p>
              <p className="mt-0.5 text-base font-semibold text-slate-900">{data.flagged_count}</p>
            </div>
            <div className="rounded-md border border-slate-200/80 bg-slate-50/70 px-3 py-2">
              <p className="text-[11px] font-medium text-slate-500">Evaluated</p>
              <p className="mt-0.5 text-base font-semibold text-slate-900">{data.evaluated_count}</p>
            </div>
            <div className="rounded-md border border-slate-200/80 bg-slate-50/70 px-3 py-2">
              <p className="text-[11px] font-medium text-slate-500">Excluded</p>
              <p className="mt-0.5 text-base font-semibold text-slate-900">
                {data.excluded_incomplete_count}
              </p>
            </div>
          </div>

          <div className="max-h-64 overflow-auto">
            <table className="w-full text-left text-xs">
              <thead>
                <tr className="border-b border-slate-200 text-[11px] font-medium text-slate-500">
                  <th className="py-2 pr-3">Issue</th>
                  <th className="py-2 pr-3">Status</th>
                  <th className="py-2 pr-3">Assignee</th>
                  <th className="py-2 pr-3 text-right">In Status / Limit</th>
                  <th className="py-2 text-right">Excess</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {items.map((item) => (
                  <tr key={item.issue_id} className="align-top text-slate-700">
                    <td className="py-2 pr-3">
                      <p className="font-medium text-slate-900">
                        {item.issue_key ?? item.issue_id}
                        {item.title ? ` — ${item.title}` : ''}
                      </p>
                      <p className="mt-0.5 text-[11px] text-slate-500">{item.reason}</p>
                    </td>
                    <td className="py-2 pr-3 whitespace-nowrap">
                      <Badge variant="outline">{item.status}</Badge>
                      {item.priority && (
                        <Badge variant="default" className="ml-1">
                          {item.priority}
                        </Badge>
                      )}
                    </td>
                    <td className="py-2 pr-3 whitespace-nowrap text-slate-700">
                      {resolveAssigneeDisplayName(memberMap, item.assignee_id)}
                    </td>
                    <td className="py-2 pr-3 whitespace-nowrap text-right tabular-nums">
                      {formatHours(item.hours_in_status)} / {formatHours(item.threshold_hours)}
                    </td>
                    <td className="py-2 whitespace-nowrap text-right font-semibold tabular-nums text-amber-700">
                      +{formatHours(item.excess_hours)}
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
