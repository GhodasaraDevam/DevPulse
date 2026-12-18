import assert from 'node:assert/strict'
import { beforeEach, describe, it } from 'node:test'
import { AxiosError, type AxiosAdapter, type InternalAxiosRequestConfig } from 'axios'
import { analyticsClient } from '../src/api/analyticsClient.ts'
import { apiClient, resetApiAuthState, setApiAccessToken } from '../src/api/client.ts'
import {
  getBottlenecks,
  getBurndown,
  getCycleTime,
  getThroughput,
  getVelocity,
  getWorkload,
} from '../src/features/analytics/api/analytics-api.ts'
import { classifyAnalyticsError } from '../src/features/analytics/lib/analytics-errors.ts'

function makeAxiosResponse(config: InternalAxiosRequestConfig, status: number, data: unknown) {
  return {
    data,
    status,
    statusText: String(status),
    headers: {},
    config,
  }
}

function makeAxiosError(config: InternalAxiosRequestConfig, status: number, data: unknown) {
  return new AxiosError(
    `Request failed with status code ${status}`,
    'ERR_BAD_REQUEST',
    config,
    null,
    makeAxiosResponse(config, status, data),
  )
}

describe('analyticsApi contract and parameter serialization', () => {
  const originalAdapter = analyticsClient.defaults.adapter
  const originalApiAdapter = apiClient.defaults.adapter

  beforeEach(() => {
    resetApiAuthState()
    analyticsClient.defaults.adapter = originalAdapter
    apiClient.defaults.adapter = originalApiAdapter
    setApiAccessToken('valid-token')
  })

  it('calls exact GET URLs with encoded IDs for all six metrics', async () => {
    const calls: Array<{ method?: string; url?: string; params?: unknown; auth?: unknown }> = []

    analyticsClient.defaults.adapter = (async (config) => {
      calls.push({
        method: config.method,
        url: config.url,
        params: config.params,
        auth: config.headers.Authorization,
      })
      return makeAxiosResponse(config, 200, {})
    }) as AxiosAdapter

    const wsId = 'ws/1'
    const projId = 'proj 2'
    const encodedWs = encodeURIComponent(wsId)
    const encodedProj = encodeURIComponent(projId)

    await getVelocity(wsId, projId)
    await getBurndown(wsId, projId)
    await getThroughput(wsId, projId)
    await getCycleTime(wsId, projId)
    await getWorkload(wsId, projId)
    await getBottlenecks(wsId, projId)

    assert.deepEqual(
      calls.map((c) => ({ method: c.method, url: c.url, params: c.params, auth: c.auth })),
      [
        {
          method: 'get',
          url: `/api/v1/analytics/workspaces/${encodedWs}/projects/${encodedProj}/velocity`,
          params: undefined,
          auth: 'Bearer valid-token',
        },
        {
          method: 'get',
          url: `/api/v1/analytics/workspaces/${encodedWs}/projects/${encodedProj}/burndown`,
          params: undefined,
          auth: 'Bearer valid-token',
        },
        {
          method: 'get',
          url: `/api/v1/analytics/workspaces/${encodedWs}/projects/${encodedProj}/throughput`,
          params: undefined,
          auth: 'Bearer valid-token',
        },
        {
          method: 'get',
          url: `/api/v1/analytics/workspaces/${encodedWs}/projects/${encodedProj}/cycle-time`,
          params: undefined,
          auth: 'Bearer valid-token',
        },
        {
          method: 'get',
          url: `/api/v1/analytics/workspaces/${encodedWs}/projects/${encodedProj}/workload`,
          params: undefined,
          auth: 'Bearer valid-token',
        },
        {
          method: 'get',
          url: `/api/v1/analytics/workspaces/${encodedWs}/projects/${encodedProj}/bottlenecks`,
          params: undefined,
          auth: 'Bearer valid-token',
        },
      ],
    )
  })

  it('serializes snake_case query parameters and omits undefined keys', async () => {
    const capturedParams: Array<Record<string, unknown> | undefined> = []

    analyticsClient.defaults.adapter = (async (config) => {
      capturedParams.push(config.params as Record<string, unknown> | undefined)
      return makeAxiosResponse(config, 200, {})
    }) as AxiosAdapter

    await getBurndown('ws-1', 'proj-1', { sprint_id: 'sprint-9' })
    await getBurndown('ws-1', 'proj-1', { sprint_id: undefined })
    await getThroughput('ws-1', 'proj-1', {
      start_date: '2026-12-01',
      end_date: '2026-12-10',
    })
    await getCycleTime('ws-1', 'proj-1', { start_date: '2026-12-01', end_date: undefined })
    await getBottlenecks('ws-1', 'proj-1', {
      in_progress_hours: 24,
      in_review_hours: undefined,
      todo_hours: 72,
    })

    assert.deepEqual(capturedParams[0], { sprint_id: 'sprint-9' })
    assert.equal(capturedParams[1], undefined)
    assert.deepEqual(capturedParams[2], {
      start_date: '2026-12-01',
      end_date: '2026-12-10',
    })
    assert.deepEqual(capturedParams[3], { start_date: '2026-12-01' })
    assert.deepEqual(capturedParams[4], {
      in_progress_hours: 24,
      todo_hours: 72,
    })
  })

  it('propagates HTTP errors and classifies 401/403/404/422/503 distinctions', async () => {
    const cases = [
      { status: 401, detail: 'Invalid or expired access token', expectedKind: 'unauthorized' },
      { status: 403, detail: 'Forbidden', expectedKind: 'forbidden' },
      { status: 404, detail: 'Project not found', expectedKind: 'not_found' },
      { status: 422, detail: 'end_date must be on or after start_date', expectedKind: 'validation_error' },
      { status: 503, detail: 'Workspace authorization verification is not configured', expectedKind: 'service_unavailable' },
    ] as const

    for (const testCase of cases) {
      apiClient.defaults.adapter = (async (config) => {
        return makeAxiosResponse(config, 200, {
          accessToken: 'refreshed-token',
          tokenType: 'Bearer',
          expiresIn: 900,
          user: { id: 'u1', fullName: 'Alex Rivera', email: 'alex@example.com' },
        })
      }) as AxiosAdapter

      analyticsClient.defaults.adapter = (async (config) => {
        throw makeAxiosError(config, testCase.status, { detail: testCase.detail })
      }) as AxiosAdapter

      let caught: unknown
      try {
        await getVelocity('ws-1', 'proj-1')
      } catch (err) {
        caught = err
      }

      assert.ok(caught instanceof AxiosError)
      const classified = classifyAnalyticsError(caught)
      assert.equal(classified.kind, testCase.expectedKind)
      assert.equal(classified.status, testCase.status)
      assert.equal(classified.detail, testCase.detail)
    }
  })
})
