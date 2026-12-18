import assert from 'node:assert/strict'
import { beforeEach, describe, it } from 'node:test'
import { AxiosError, AxiosHeaders, type AxiosAdapter, type InternalAxiosRequestConfig } from 'axios'
import {
  apiClient,
  getApiAccessToken,
  getApiSessionEpoch,
  invalidateApiSession,
  refreshSession,
  registerApiAuthHooks,
  resetApiAuthState,
  setApiAccessToken,
} from '../src/api/client.ts'
import { normalizeApiError } from '../src/lib/api-error.ts'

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

describe('normalizeApiError', () => {
  it('normalizes backend validation errors with field details', () => {
    const config = { headers: new AxiosHeaders() } as InternalAxiosRequestConfig
    const error = makeAxiosError(config, 400, {
      error: 'validation_error',
      message: 'Request validation failed',
      details: {
        email: 'Email format is invalid',
        password: 'Password must be between 8 and 128 characters',
      },
    })

    const normalized = normalizeApiError(error)
    assert.equal(normalized.status, 400)
    assert.equal(normalized.code, 'validation_error')
    assert.equal(normalized.message, 'Request validation failed')
    assert.deepEqual(normalized.fieldErrors, {
      email: 'Email format is invalid',
      password: 'Password must be between 8 and 128 characters',
    })
  })

  it('normalizes network errors safely without exposing internals', () => {
    const config = { headers: new AxiosHeaders() } as InternalAxiosRequestConfig
    const error = new AxiosError('Network Error', 'ERR_NETWORK', config)

    const normalized = normalizeApiError(error)
    assert.equal(normalized.status, null)
    assert.equal(normalized.code, 'network_error')
    assert.equal(
      normalized.message,
      'Unable to reach the server. Please check your connection and try again.',
    )
  })
})

describe('apiClient 401 refresh and token handling', () => {
  const originalAdapter = apiClient.defaults.adapter

  beforeEach(() => {
    resetApiAuthState()
    apiClient.defaults.adapter = originalAdapter
  })

  it('attaches Authorization header only when an access token exists', async () => {
    const capturedAuthHeaders: Array<string | undefined> = []

    const adapter: AxiosAdapter = async (config) => {
      capturedAuthHeaders.push(config.headers.Authorization as string | undefined)
      return makeAxiosResponse(config, 200, { ok: true })
    }
    apiClient.defaults.adapter = adapter

    await apiClient.get('/api/v1/workspaces')
    setApiAccessToken('token-123')
    await apiClient.get('/api/v1/workspaces')

    assert.equal(capturedAuthHeaders[0], undefined)
    assert.equal(capturedAuthHeaders[1], 'Bearer token-123')
  })

  it('triggers only one refresh for multiple concurrent 401 responses and retries each once', async () => {
    let refreshCount = 0
    let onRefreshSuccessCalls = 0

    const unregister = registerApiAuthHooks({
      onRefreshSuccess: () => {
        onRefreshSuccessCalls += 1
      },
    })

    setApiAccessToken('expired-token')

    const adapter: AxiosAdapter = async (config) => {
      if (config.url === '/api/v1/auth/refresh') {
        refreshCount += 1
        await new Promise((resolve) => setTimeout(resolve, 15))
        return makeAxiosResponse(config, 200, {
          accessToken: 'fresh-token',
          tokenType: 'Bearer',
          expiresIn: 900,
          user: { id: 'u1', fullName: 'Alex Rivera', email: 'alex@example.com' },
        })
      }

      if (config.headers.Authorization === 'Bearer expired-token') {
        throw makeAxiosError(config, 401, { error: 'unauthorized', message: 'Expired' })
      }

      return makeAxiosResponse(config, 200, { url: config.url, token: config.headers.Authorization })
    }

    apiClient.defaults.adapter = adapter

    const [res1, res2, res3] = await Promise.all([
      apiClient.get('/api/v1/workspaces'),
      apiClient.get('/api/v1/projects'),
      apiClient.get('/api/v1/issues'),
    ])

    unregister()

    assert.equal(refreshCount, 1)
    assert.equal(onRefreshSuccessCalls, 1)
    assert.equal(getApiAccessToken(), 'fresh-token')
    assert.equal(res1.data.token, 'Bearer fresh-token')
    assert.equal(res2.data.token, 'Bearer fresh-token')
    assert.equal(res3.data.token, 'Bearer fresh-token')
  })

  it('does not enter an infinite refresh loop if the retried request also returns 401', async () => {
    let refreshCount = 0
    let protectedCalls = 0
    let failureHookCalled = 0

    const unregister = registerApiAuthHooks({
      onRefreshFailure: () => {
        failureHookCalled += 1
      },
    })

    setApiAccessToken('stale-token')

    const adapter: AxiosAdapter = async (config) => {
      if (config.url === '/api/v1/auth/refresh') {
        refreshCount += 1
        return makeAxiosResponse(config, 200, {
          accessToken: 'new-token-still-rejected',
          tokenType: 'Bearer',
          expiresIn: 900,
          user: { id: 'u1', fullName: 'Alex Rivera', email: 'alex@example.com' },
        })
      }

      protectedCalls += 1
      throw makeAxiosError(config, 401, { error: 'unauthorized', message: 'Still unauthorized' })
    }

    apiClient.defaults.adapter = adapter

    await assert.rejects(() => apiClient.get('/api/v1/workspaces'), (err: unknown) => {
      return err instanceof AxiosError && err.response?.status === 401
    })

    unregister()

    assert.equal(refreshCount, 1)
    assert.equal(protectedCalls, 2)
    assert.equal(failureHookCalled, 0)
  })

  it('clears token and invokes onRefreshFailure when refresh fails', async () => {
    let failureHookCalled = 0
    const unregister = registerApiAuthHooks({
      onRefreshFailure: () => {
        failureHookCalled += 1
      },
    })

    setApiAccessToken('expired-token')

    const adapter: AxiosAdapter = async (config) => {
      if (config.url === '/api/v1/auth/refresh') {
        throw makeAxiosError(config, 401, { error: 'unauthorized', message: 'Invalid refresh token' })
      }
      throw makeAxiosError(config, 401, { error: 'unauthorized', message: 'Expired' })
    }

    apiClient.defaults.adapter = adapter

    await assert.rejects(() => apiClient.get('/api/v1/workspaces'))
    unregister()

    assert.equal(getApiAccessToken(), null)
    assert.equal(failureHookCalled, 1)
  })

  it('does not attempt refresh on auth endpoints (login, register, refresh, logout)', async () => {
    let refreshCount = 0

    const adapter: AxiosAdapter = async (config) => {
      if (config.url === '/api/v1/auth/refresh') {
        refreshCount += 1
      }
      throw makeAxiosError(config, 401, { error: 'unauthorized', message: 'Unauthorized' })
    }

    apiClient.defaults.adapter = adapter

    await assert.rejects(() => apiClient.post('/api/v1/auth/login', { email: 'a@b.com', password: 'x' }))
    await assert.rejects(() => apiClient.post('/api/v1/auth/refresh'))

    assert.equal(refreshCount, 1)
  })
})

describe('shared startup and StrictMode refresh concurrency', () => {
  const originalAdapter = apiClient.defaults.adapter

  beforeEach(() => {
    resetApiAuthState()
    apiClient.defaults.adapter = originalAdapter
  })

  it('shares one HTTP request across two simultaneous startup refreshSession calls', async () => {
    let refreshCount = 0

    apiClient.defaults.adapter = async (config) => {
      if (config.url === '/api/v1/auth/refresh') {
        refreshCount += 1
        await new Promise((resolve) => setTimeout(resolve, 15))
        return makeAxiosResponse(config, 200, {
          accessToken: 'startup-token',
          tokenType: 'Bearer',
          expiresIn: 900,
          user: { id: 'u1', fullName: 'Alex Rivera', email: 'alex@example.com' },
        })
      }
      throw new Error(`Unexpected URL: ${config.url}`)
    }

    const [first, second] = await Promise.all([refreshSession(), refreshSession()])

    assert.equal(refreshCount, 1)
    assert.equal(first.accessToken, 'startup-token')
    assert.equal(second.accessToken, 'startup-token')
    assert.equal(getApiAccessToken(), 'startup-token')
  })

  it('delivers the shared refresh result to the second caller when the first StrictMode caller becomes inactive', async () => {
    let refreshCount = 0
    let active1 = true
    const active2 = true
    let appliedCount = 0

    apiClient.defaults.adapter = async (config) => {
      refreshCount += 1
      await new Promise((resolve) => setTimeout(resolve, 15))
      return makeAxiosResponse(config, 200, {
        accessToken: 'strictmode-token',
        tokenType: 'Bearer',
        expiresIn: 900,
        user: { id: 'u1', fullName: 'Alex Rivera', email: 'alex@example.com' },
      })
    }

    const p1 = refreshSession().then((auth) => {
      if (active1) appliedCount += 1
      return auth
    })

    // Simulate StrictMode cleanup of first mount before second mount runs
    active1 = false

    const p2 = refreshSession().then((auth) => {
      if (active2) appliedCount += 1
      return auth
    })

    const [res1, res2] = await Promise.all([p1, p2])

    assert.equal(refreshCount, 1)
    assert.equal(appliedCount, 1)
    assert.equal(res1.accessToken, 'strictmode-token')
    assert.equal(res2.accessToken, 'strictmode-token')
    assert.equal(getApiAccessToken(), 'strictmode-token')
  })

  it('clears the shared promise on failure so a later refresh can be attempted', async () => {
    let attempt = 0

    apiClient.defaults.adapter = async (config) => {
      attempt += 1
      if (attempt === 1) {
        throw makeAxiosError(config, 401, { error: 'unauthorized', message: 'No cookie' })
      }
      return makeAxiosResponse(config, 200, {
        accessToken: 'recovered-token',
        tokenType: 'Bearer',
        expiresIn: 900,
        user: { id: 'u1', fullName: 'Alex Rivera', email: 'alex@example.com' },
      })
    }

    await assert.rejects(() => refreshSession())
    assert.equal(getApiAccessToken(), null)

    const secondResult = await refreshSession()
    assert.equal(attempt, 2)
    assert.equal(secondResult.accessToken, 'recovered-token')
    assert.equal(getApiAccessToken(), 'recovered-token')
  })

  it('shares one refresh request between startup refreshSession and a simultaneous 401 recovery', async () => {
    let refreshCount = 0
    setApiAccessToken('expired-token')

    apiClient.defaults.adapter = async (config) => {
      if (config.url === '/api/v1/auth/refresh') {
        refreshCount += 1
        await new Promise((resolve) => setTimeout(resolve, 15))
        return makeAxiosResponse(config, 200, {
          accessToken: 'shared-fresh-token',
          tokenType: 'Bearer',
          expiresIn: 900,
          user: { id: 'u1', fullName: 'Alex Rivera', email: 'alex@example.com' },
        })
      }

      if (config.headers.Authorization === 'Bearer expired-token') {
        throw makeAxiosError(config, 401, { error: 'unauthorized', message: 'Expired' })
      }

      return makeAxiosResponse(config, 200, { token: config.headers.Authorization })
    }

    const [startupAuth, apiResponse] = await Promise.all([
      refreshSession(),
      apiClient.get('/api/v1/workspaces'),
    ])

    assert.equal(refreshCount, 1)
    assert.equal(startupAuth.accessToken, 'shared-fresh-token')
    assert.equal(apiResponse.data.token, 'Bearer shared-fresh-token')
  })

  it('prevents a late refresh response from restoring the session after logout clears it', async () => {
    let refreshSuccessHookCalled = 0
    const unregister = registerApiAuthHooks({
      onRefreshSuccess: () => {
        refreshSuccessHookCalled += 1
      },
    })

    apiClient.defaults.adapter = async (config) => {
      await new Promise((resolve) => setTimeout(resolve, 20))
      return makeAxiosResponse(config, 200, {
        accessToken: 'stale-restored-token',
        tokenType: 'Bearer',
        expiresIn: 900,
        user: { id: 'u1', fullName: 'Alex Rivera', email: 'alex@example.com' },
      })
    }

    const inflight = refreshSession()
    // Simulate logout occurring while the refresh request is still in flight
    invalidateApiSession()

    await assert.rejects(() => inflight, /Session changed while refresh was in flight/)
    unregister()

    assert.equal(getApiAccessToken(), null)
    assert.equal(refreshSuccessHookCalled, 0)
  })

  it('does not overwrite a newer login token when an old refresh succeeds or fails', async () => {
    let successHooks = 0
    let failureHooks = 0
    const unregister = registerApiAuthHooks({
      onRefreshSuccess: () => {
        successHooks += 1
      },
      onRefreshFailure: () => {
        failureHooks += 1
      },
    })

    // Case 1: Old refresh succeeds after newer login
    apiClient.defaults.adapter = async (config) => {
      await new Promise((resolve) => setTimeout(resolve, 15))
      return makeAxiosResponse(config, 200, {
        accessToken: 'stale-token',
        tokenType: 'Bearer',
        expiresIn: 900,
        user: { id: 'u1', fullName: 'Old User', email: 'old@example.com' },
      })
    }

    const startEpoch1 = getApiSessionEpoch()
    const inflightSuccess = refreshSession()
    setApiAccessToken('newer-login-token')

    await assert.rejects(() => inflightSuccess, /Session changed while refresh was in flight/)
    assert.notEqual(getApiSessionEpoch(), startEpoch1)
    assert.equal(getApiAccessToken(), 'newer-login-token')
    assert.equal(successHooks, 0)
    assert.equal(failureHooks, 0)

    // Case 2: Old refresh fails after newer login
    apiClient.defaults.adapter = async (config) => {
      await new Promise((resolve) => setTimeout(resolve, 15))
      throw makeAxiosError(config, 401, { error: 'unauthorized', message: 'Expired' })
    }

    const startEpoch2 = getApiSessionEpoch()
    const inflightFailure = refreshSession()
    setApiAccessToken('newest-login-token')

    await assert.rejects(() => inflightFailure)
    unregister()

    assert.notEqual(getApiSessionEpoch(), startEpoch2)
    assert.equal(getApiAccessToken(), 'newest-login-token')
    assert.equal(failureHooks, 0)
  })
})
