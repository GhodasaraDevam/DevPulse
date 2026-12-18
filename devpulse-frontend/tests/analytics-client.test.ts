import assert from 'node:assert/strict'
import { beforeEach, describe, it } from 'node:test'
import { AxiosError, type AxiosAdapter, type InternalAxiosRequestConfig } from 'axios'
import { analyticsClient } from '../src/api/analyticsClient.ts'
import {
  apiClient,
  getApiAccessToken,
  invalidateApiSession,
  registerApiAuthHooks,
  resetApiAuthState,
  setApiAccessToken,
} from '../src/api/client.ts'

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

describe('analyticsClient authentication and 401 refresh behavior', () => {
  const originalAnalyticsAdapter = analyticsClient.defaults.adapter
  const originalApiAdapter = apiClient.defaults.adapter

  beforeEach(() => {
    resetApiAuthState()
    analyticsClient.defaults.adapter = originalAnalyticsAdapter
    apiClient.defaults.adapter = originalApiAdapter
  })

  it('attaches Authorization Bearer header when token exists and omits it when missing', async () => {
    const capturedAuthHeaders: Array<string | undefined> = []

    analyticsClient.defaults.adapter = (async (config) => {
      capturedAuthHeaders.push(config.headers.Authorization as string | undefined)
      return makeAxiosResponse(config, 200, { ok: true })
    }) as AxiosAdapter

    await analyticsClient.get('/api/v1/analytics/workspaces/ws-1/projects/p-1/velocity')
    setApiAccessToken('analytics-token-123')
    await analyticsClient.get('/api/v1/analytics/workspaces/ws-1/projects/p-1/velocity')

    assert.equal(capturedAuthHeaders[0], undefined)
    assert.equal(capturedAuthHeaders[1], 'Bearer analytics-token-123')
  })

  it('refreshes on 401 via shared refreshSession and retries once with the new token', async () => {
    let refreshCalls = 0
    let analyticsCalls = 0
    setApiAccessToken('expired-token')

    apiClient.defaults.adapter = (async (config) => {
      if (config.url === '/api/v1/auth/refresh') {
        refreshCalls += 1
        return makeAxiosResponse(config, 200, {
          accessToken: 'fresh-token',
          tokenType: 'Bearer',
          expiresIn: 900,
          user: { id: 'u1', fullName: 'Alex Rivera', email: 'alex@example.com' },
        })
      }
      throw new Error(`Unexpected apiClient URL: ${config.url}`)
    }) as AxiosAdapter

    analyticsClient.defaults.adapter = (async (config) => {
      analyticsCalls += 1
      if (config.headers.Authorization === 'Bearer expired-token') {
        throw makeAxiosError(config, 401, { detail: 'Invalid or expired access token' })
      }
      return makeAxiosResponse(config, 200, { token: config.headers.Authorization })
    }) as AxiosAdapter

    const res = await analyticsClient.get('/api/v1/analytics/workspaces/ws-1/projects/p-1/velocity')

    assert.equal(refreshCalls, 1)
    assert.equal(analyticsCalls, 2)
    assert.equal(getApiAccessToken(), 'fresh-token')
    assert.equal(res.data.token, 'Bearer fresh-token')
  })

  it('uses single-flight refresh for concurrent 401 responses on analyticsClient', async () => {
    let refreshCalls = 0
    setApiAccessToken('expired-token')

    apiClient.defaults.adapter = (async (config) => {
      if (config.url === '/api/v1/auth/refresh') {
        refreshCalls += 1
        await new Promise((resolve) => setTimeout(resolve, 15))
        return makeAxiosResponse(config, 200, {
          accessToken: 'shared-fresh-token',
          tokenType: 'Bearer',
          expiresIn: 900,
          user: { id: 'u1', fullName: 'Alex Rivera', email: 'alex@example.com' },
        })
      }
      throw new Error(`Unexpected apiClient URL: ${config.url}`)
    }) as AxiosAdapter

    analyticsClient.defaults.adapter = (async (config) => {
      if (config.headers.Authorization === 'Bearer expired-token') {
        throw makeAxiosError(config, 401, { detail: 'Expired' })
      }
      return makeAxiosResponse(config, 200, { url: config.url, token: config.headers.Authorization })
    }) as AxiosAdapter

    const [r1, r2, r3] = await Promise.all([
      analyticsClient.get('/api/v1/analytics/workspaces/ws-1/projects/p-1/velocity'),
      analyticsClient.get('/api/v1/analytics/workspaces/ws-1/projects/p-1/throughput'),
      analyticsClient.get('/api/v1/analytics/workspaces/ws-1/projects/p-1/workload'),
    ])

    assert.equal(refreshCalls, 1)
    assert.equal(r1.data.token, 'Bearer shared-fresh-token')
    assert.equal(r2.data.token, 'Bearer shared-fresh-token')
    assert.equal(r3.data.token, 'Bearer shared-fresh-token')
  })

  it('does not enter an infinite refresh loop if retried analytics request still returns 401', async () => {
    let refreshCalls = 0
    let analyticsCalls = 0
    setApiAccessToken('stale-token')

    apiClient.defaults.adapter = (async (config) => {
      refreshCalls += 1
      return makeAxiosResponse(config, 200, {
        accessToken: 'still-rejected-token',
        tokenType: 'Bearer',
        expiresIn: 900,
        user: { id: 'u1', fullName: 'Alex Rivera', email: 'alex@example.com' },
      })
    }) as AxiosAdapter

    analyticsClient.defaults.adapter = (async (config) => {
      analyticsCalls += 1
      throw makeAxiosError(config, 401, { detail: 'Still unauthorized' })
    }) as AxiosAdapter

    await assert.rejects(
      () => analyticsClient.get('/api/v1/analytics/workspaces/ws-1/projects/p-1/velocity'),
      (err: unknown) => err instanceof AxiosError && err.response?.status === 401,
    )

    assert.equal(refreshCalls, 1)
    assert.equal(analyticsCalls, 2)
  })

  it('does not trigger refresh on 403, 404, 422, or 503 responses', async () => {
    let refreshCalls = 0
    setApiAccessToken('valid-token')

    apiClient.defaults.adapter = (async () => {
      refreshCalls += 1
      throw new Error('refreshSession should not be called')
    }) as AxiosAdapter

    for (const status of [403, 404, 422, 503]) {
      analyticsClient.defaults.adapter = (async (config) => {
        throw makeAxiosError(config, status, { detail: `Error ${status}` })
      }) as AxiosAdapter

      await assert.rejects(
        () => analyticsClient.get('/api/v1/analytics/workspaces/ws-1/projects/p-1/velocity'),
        (err: unknown) => err instanceof AxiosError && err.response?.status === status,
      )
    }

    assert.equal(refreshCalls, 0)
  })

  it('preserves stale session protection when session is invalidated during refresh', async () => {
    let refreshSuccessHooks = 0
    const unregister = registerApiAuthHooks({
      onRefreshSuccess: () => {
        refreshSuccessHooks += 1
      },
    })

    setApiAccessToken('expired-token')

    let markRefreshStarted!: () => void
    const refreshStarted = new Promise<void>((resolve) => {
      markRefreshStarted = resolve
    })

    apiClient.defaults.adapter = (async (config) => {
      markRefreshStarted()
      await new Promise((resolve) => setTimeout(resolve, 20))
      return makeAxiosResponse(config, 200, {
        accessToken: 'stale-restored-token',
        tokenType: 'Bearer',
        expiresIn: 900,
        user: { id: 'u1', fullName: 'Alex Rivera', email: 'alex@example.com' },
      })
    }) as AxiosAdapter

    analyticsClient.defaults.adapter = (async (config) => {
      throw makeAxiosError(config, 401, { detail: 'Expired' })
    }) as AxiosAdapter

    const reqPromise = analyticsClient.get(
      '/api/v1/analytics/workspaces/ws-1/projects/p-1/velocity',
    )
    await refreshStarted
    invalidateApiSession()

    await assert.rejects(() => reqPromise, /Session changed while refresh was in flight/)
    unregister()

    assert.equal(getApiAccessToken(), null)
    assert.equal(refreshSuccessHooks, 0)
  })
})
