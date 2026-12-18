import assert from 'node:assert/strict'
import { describe, it } from 'node:test'
import { AxiosError, AxiosHeaders, type InternalAxiosRequestConfig } from 'axios'
import {
  buildWorkloadChartData,
  formatAnalyticsDate,
  formatHours,
  formatPercentage,
  getAnalyticsErrorPresentation,
  parseBottleneckThresholds,
} from '../src/features/analytics/lib/analytics-presentation.ts'
import { buildWorkspaceMemberMap } from '../src/features/analytics/lib/member-lookup.ts'
import type { WorkloadResponse } from '../src/types/analytics.ts'

function makeAxiosError(status: number, data: unknown): AxiosError {
  const config = { headers: new AxiosHeaders() } as InternalAxiosRequestConfig
  return new AxiosError(
    `HTTP ${status}`,
    'ERR_BAD_REQUEST',
    config,
    null,
    {
      data,
      status,
      statusText: String(status),
      headers: {},
      config,
    },
  )
}

describe('getAnalyticsErrorPresentation', () => {
  it('distinguishes 401, 403, 422, 503, and network errors', () => {
    const e401 = getAnalyticsErrorPresentation(makeAxiosError(401, { detail: 'Invalid token' }))
    assert.equal(e401.kind, 'unauthorized')
    assert.equal(e401.status, 401)
    assert.equal(e401.canRetry, false)

    const e403 = getAnalyticsErrorPresentation(makeAxiosError(403, { detail: 'Forbidden' }))
    assert.equal(e403.kind, 'forbidden')
    assert.equal(e403.canRetry, false)

    const e422 = getAnalyticsErrorPresentation(
      makeAxiosError(422, { detail: 'end_date must be on or after start_date' }),
    )
    assert.equal(e422.kind, 'validation_error')
    assert.equal(e422.description, 'end_date must be on or after start_date')
    assert.equal(e422.canRetry, false)

    const e503 = getAnalyticsErrorPresentation(
      makeAxiosError(503, { detail: 'Workspace authorization verification is not configured' }),
    )
    assert.equal(e503.kind, 'service_unavailable')
    assert.equal(e503.canRetry, true)

    const config = { headers: new AxiosHeaders() } as InternalAxiosRequestConfig
    const netErr = getAnalyticsErrorPresentation(new AxiosError('Network Error', 'ERR_NETWORK', config))
    assert.equal(netErr.kind, 'network_error')
    assert.equal(netErr.canRetry, true)
  })

  it('distinguishes burndown 404 Sprint not found from 404 Project not found', () => {
    const sprint404 = getAnalyticsErrorPresentation(
      makeAxiosError(404, { detail: 'Sprint not found' }),
      'burndown',
    )
    assert.equal(sprint404.kind, 'not_found')
    assert.match(sprint404.title, /Sprint not found/i)

    const project404 = getAnalyticsErrorPresentation(
      makeAxiosError(404, { detail: 'Project not found' }),
      'burndown',
    )
    assert.equal(project404.kind, 'not_found')
    assert.match(project404.title, /Analytics projection unavailable/i)
    assert.match(project404.description, /backfill is not implemented/i)
  })
})

describe('analytics formatting and workload helpers', () => {
  it('formats null and numeric hours, percentages, and dates safely', () => {
    assert.equal(formatHours(null), '—')
    assert.equal(formatHours(undefined), '—')
    assert.equal(formatHours(Number.NaN), '—')
    assert.equal(formatHours(12.34), '12.3h')

    assert.equal(formatPercentage(0.6667), '66.7%')
    assert.equal(formatPercentage(0), '0%')

    assert.equal(formatAnalyticsDate(null), '—')
    assert.equal(formatAnalyticsDate('2026-12-01T14:30:00Z'), '2026-12-01')
  })

  it('builds workload chart data with member names, unassigned, and unknown UUID fallback', () => {
    const memberMap = buildWorkspaceMemberMap([
      {
        userId: 'u-1',
        fullName: 'Alex Rivera',
        email: 'alex@example.com',
        role: 'ADMIN',
        joinedAt: '2026-12-01T00:00:00Z',
      },
    ])

    const workload: WorkloadResponse = {
      workspace_id: 'ws-1',
      project_id: 'proj-1',
      total_issues: 6,
      members: [
        {
          assignee_id: 'u-1',
          total_issues: 3,
          open_issues: 2,
          by_status: { IN_PROGRESS: 2, DONE: 1 },
          by_priority: { HIGH: 2, LOW: 1 },
        },
        {
          assignee_id: 'u-unknown',
          total_issues: 1,
          open_issues: 1,
          by_status: { TODO: 1 },
          by_priority: { MEDIUM: 1 },
        },
      ],
      unassigned: {
        assignee_id: null,
        total_issues: 2,
        open_issues: 2,
        by_status: { TODO: 2 },
        by_priority: { LOW: 2 },
      },
      limitations: ['Domain events contain assigneeId UUIDs without user display names or emails.'],
    }

    const rows = buildWorkloadChartData(workload, memberMap)
    assert.equal(rows.length, 3)
    assert.equal(rows[0].assigneeLabel, 'Alex Rivera')
    assert.equal(rows[0].openIssues, 2)
    assert.equal(rows[0].closedIssues, 1)
    assert.equal(rows[1].assigneeLabel, 'u-unknown')
    assert.equal(rows[2].assigneeLabel, 'Unassigned')
  })

  it('validates bottleneck threshold inputs', () => {
    assert.deepEqual(
      parseBottleneckThresholds({
        inProgressHours: '',
        inReviewHours: '24',
        todoHours: '72.5',
        defaultHours: '',
      }),
      {
        params: { in_review_hours: 24, todo_hours: 72.5 },
        error: null,
      },
    )

    const zeroResult = parseBottleneckThresholds({
      inProgressHours: '0',
      inReviewHours: '',
      todoHours: '',
      defaultHours: '',
    })
    assert.match(zeroResult.error ?? '', /positive number/i)

    const negResult = parseBottleneckThresholds({
      inProgressHours: '',
      inReviewHours: '-10',
      todoHours: '',
      defaultHours: '',
    })
    assert.match(negResult.error ?? '', /positive number/i)
  })
})
