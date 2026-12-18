import assert from 'node:assert/strict'
import { describe, it } from 'node:test'
import { AxiosError, AxiosHeaders, type InternalAxiosRequestConfig } from 'axios'
import {
  isValidAnalyticsDateRange,
  isValidBottleneckParams,
  shouldRetryAnalyticsRequest,
} from '../src/features/analytics/hooks/use-analytics.ts'
import {
  analyticsKeys,
  invalidateProjectAnalyticsQueries,
} from '../src/features/analytics/lib/analytics-query-keys.ts'
import {
  buildWorkspaceMemberMap,
  resolveAssigneeDisplayName,
} from '../src/features/analytics/lib/member-lookup.ts'

function makeAxiosStatusError(status: number): AxiosError {
  const config = { headers: new AxiosHeaders() } as InternalAxiosRequestConfig
  return new AxiosError(
    `HTTP ${status}`,
    'ERR_BAD_REQUEST',
    config,
    null,
    {
      data: { detail: `Status ${status}` },
      status,
      statusText: String(status),
      headers: {},
      config,
    },
  )
}

describe('analyticsKeys isolation and invalidation', () => {
  it('isolates keys by workspaceId and projectId', () => {
    assert.notDeepEqual(
      analyticsKeys.velocity('ws-1', 'proj-1'),
      analyticsKeys.velocity('ws-2', 'proj-1'),
    )
    assert.notDeepEqual(
      analyticsKeys.velocity('ws-1', 'proj-1'),
      analyticsKeys.velocity('ws-1', 'proj-2'),
    )
    assert.notDeepEqual(
      analyticsKeys.workload('ws-1', 'proj-1'),
      analyticsKeys.workload('ws-1', 'proj-2'),
    )
  })

  it('isolates burndown keys by sprint_id', () => {
    assert.notDeepEqual(
      analyticsKeys.burndown('ws-1', 'proj-1'),
      analyticsKeys.burndown('ws-1', 'proj-1', { sprint_id: 's-1' }),
    )
    assert.notDeepEqual(
      analyticsKeys.burndown('ws-1', 'proj-1', { sprint_id: 's-1' }),
      analyticsKeys.burndown('ws-1', 'proj-1', { sprint_id: 's-2' }),
    )
  })

  it('isolates throughput and cycleTime keys by date range', () => {
    assert.notDeepEqual(
      analyticsKeys.throughput('ws-1', 'proj-1', { start_date: '2026-12-01', end_date: '2026-12-07' }),
      analyticsKeys.throughput('ws-1', 'proj-1', { start_date: '2026-12-01', end_date: '2026-12-14' }),
    )
    assert.notDeepEqual(
      analyticsKeys.cycleTime('ws-1', 'proj-1', { start_date: '2026-12-01' }),
      analyticsKeys.cycleTime('ws-1', 'proj-1', { end_date: '2026-12-14' }),
    )
  })

  it('isolates bottlenecks keys by threshold parameters', () => {
    assert.notDeepEqual(
      analyticsKeys.bottlenecks('ws-1', 'proj-1', { in_progress_hours: 24 }),
      analyticsKeys.bottlenecks('ws-1', 'proj-1', { in_progress_hours: 48 }),
    )
    assert.notDeepEqual(
      analyticsKeys.bottlenecks('ws-1', 'proj-1', { in_review_hours: 12 }),
      analyticsKeys.bottlenecks('ws-1', 'proj-1'),
    )
  })

  it('invalidates project analytics subtree via invalidateProjectAnalyticsQueries', async () => {
    const invalidated: Array<readonly unknown[]> = []
    await invalidateProjectAnalyticsQueries(
      {
        invalidateQueries: ({ queryKey }) => {
          invalidated.push(queryKey)
        },
      },
      'ws-1',
      'proj-1',
    )

    assert.deepEqual(invalidated, [['workspaces', 'ws-1', 'projects', 'proj-1', 'analytics']])
  })
})

describe('analytics hook parameter validation and retry policy', () => {
  it('validates date ranges before firing requests', () => {
    assert.equal(isValidAnalyticsDateRange(undefined), true)
    assert.equal(isValidAnalyticsDateRange({ start_date: '2026-12-01' }), true)
    assert.equal(
      isValidAnalyticsDateRange({ start_date: '2026-12-01', end_date: '2026-12-01' }),
      true,
    )
    assert.equal(
      isValidAnalyticsDateRange({ start_date: '2026-12-01', end_date: '2026-12-10' }),
      true,
    )
    assert.equal(
      isValidAnalyticsDateRange({ start_date: '2026-12-10', end_date: '2026-12-01' }),
      false,
    )
  })

  it('validates positive bottleneck thresholds', () => {
    assert.equal(isValidBottleneckParams(undefined), true)
    assert.equal(isValidBottleneckParams({ in_progress_hours: 24, in_review_hours: 12 }), true)
    assert.equal(isValidBottleneckParams({ in_progress_hours: 0 }), false)
    assert.equal(isValidBottleneckParams({ todo_hours: -5 }), false)
    assert.equal(isValidBottleneckParams({ default_hours: Number.NaN }), false)
  })

  it('skips retry for 400, 401, 403, 404, 422 and retries once for 503/network errors', () => {
    for (const status of [400, 401, 403, 404, 422]) {
      assert.equal(shouldRetryAnalyticsRequest(0, makeAxiosStatusError(status)), false)
    }
    assert.equal(shouldRetryAnalyticsRequest(0, makeAxiosStatusError(503)), true)
    assert.equal(shouldRetryAnalyticsRequest(1, makeAxiosStatusError(503)), false)
    assert.equal(shouldRetryAnalyticsRequest(0, new Error('Network failure')), true)
    assert.equal(shouldRetryAnalyticsRequest(1, new Error('Network failure')), false)
  })
})

describe('workspace member identity lookup helpers', () => {
  it('resolves assignee_id to member fullName or email without extra API calls', () => {
    const memberMap = buildWorkspaceMemberMap([
      {
        userId: 'u-1',
        fullName: 'Alex Rivera',
        email: 'alex@example.com',
        role: 'ADMIN',
        joinedAt: '2026-12-01T00:00:00Z',
      },
    ])

    assert.equal(resolveAssigneeDisplayName(memberMap, 'u-1'), 'Alex Rivera')
    assert.equal(resolveAssigneeDisplayName(memberMap, null), 'Unassigned')
    assert.equal(resolveAssigneeDisplayName(memberMap, 'unknown-uuid'), 'unknown-uuid')
  })
})
