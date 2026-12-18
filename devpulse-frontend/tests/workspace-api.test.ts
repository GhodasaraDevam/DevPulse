import assert from 'node:assert/strict'
import { beforeEach, describe, it } from 'node:test'
import { AxiosError, type AxiosAdapter, type InternalAxiosRequestConfig } from 'axios'
import { apiClient, resetApiAuthState, setApiAccessToken } from '../src/api/client.ts'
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

describe('workspace API contract via apiClient', () => {
  const originalAdapter = apiClient.defaults.adapter

  beforeEach(() => {
    resetApiAuthState()
    apiClient.defaults.adapter = originalAdapter
    setApiAccessToken('valid-access-token')
  })

  it('fetches workspace list from GET /api/v1/workspaces with Bearer token', async () => {
    let capturedUrl: string | undefined
    let capturedMethod: string | undefined
    let capturedAuth: string | undefined

    const adapter: AxiosAdapter = async (config) => {
      capturedUrl = config.url
      capturedMethod = config.method
      capturedAuth = config.headers.Authorization as string | undefined
      return makeAxiosResponse(config, 200, [
        {
          id: 'ws-1',
          name: 'Core Platform',
          slug: 'core-platform',
          description: 'Backend and API services',
          role: 'ADMIN',
          createdAt: '2026-12-06T10:00:00Z',
          updatedAt: '2026-12-06T10:00:00Z',
        },
      ])
    }
    apiClient.defaults.adapter = adapter

    const response = await apiClient.get('/api/v1/workspaces')

    assert.equal(capturedMethod, 'get')
    assert.equal(capturedUrl, '/api/v1/workspaces')
    assert.equal(capturedAuth, 'Bearer valid-access-token')
    assert.equal(Array.isArray(response.data), true)
    assert.equal(response.data[0].slug, 'core-platform')
    assert.equal(response.data[0].role, 'ADMIN')
  })

  it('creates a workspace via POST /api/v1/workspaces and normalizes validation errors', async () => {
    let capturedBody: string | undefined

    const adapter: AxiosAdapter = async (config) => {
      capturedBody = typeof config.data === 'string' ? config.data : JSON.stringify(config.data)
      if (capturedBody.includes('"name":"x"')) {
        throw makeAxiosError(config, 400, {
          error: 'validation_error',
          message: 'Request validation failed',
          details: {
            name: 'Workspace name must be between 2 and 150 characters',
          },
        })
      }
      return makeAxiosResponse(config, 201, {
        id: 'ws-2',
        name: 'Mobile Apps',
        slug: 'mobile-apps',
        description: null,
        role: 'ADMIN',
        createdAt: '2026-12-06T11:00:00Z',
        updatedAt: '2026-12-06T11:00:00Z',
      })
    }
    apiClient.defaults.adapter = adapter

    const created = await apiClient.post('/api/v1/workspaces', { name: 'Mobile Apps' })
    assert.equal(created.status, 201)
    assert.equal(created.data.name, 'Mobile Apps')
    assert.equal(created.data.role, 'ADMIN')

    let caughtError: unknown
    try {
      await apiClient.post('/api/v1/workspaces', { name: 'x' })
    } catch (err) {
      caughtError = err
    }

    const normalized = normalizeApiError(caughtError)
    assert.equal(normalized.status, 400)
    assert.equal(normalized.code, 'validation_error')
    assert.equal(
      normalized.fieldErrors.name,
      'Workspace name must be between 2 and 150 characters',
    )
  })

  it('fetches workspace details from GET /api/v1/workspaces/{workspaceId} and handles 404/403', async () => {
    apiClient.defaults.adapter = async (config) => {
      if (config.url === '/api/v1/workspaces/ws-1') {
        return makeAxiosResponse(config, 200, {
          id: 'ws-1',
          name: 'Core Platform',
          slug: 'core-platform',
          description: 'Backend services',
          role: 'ADMIN',
          createdAt: '2026-12-06T10:00:00Z',
          updatedAt: '2026-12-06T10:00:00Z',
        })
      }
      if (config.url === '/api/v1/workspaces/missing') {
        throw makeAxiosError(config, 404, {
          error: 'not_found',
          message: 'Workspace not found',
          details: {},
        })
      }
      throw makeAxiosError(config, 403, {
        error: 'forbidden',
        message: 'Insufficient workspace permissions',
        details: {},
      })
    }

    const detail = await apiClient.get('/api/v1/workspaces/ws-1')
    assert.equal(detail.status, 200)
    assert.equal(detail.data.name, 'Core Platform')

    let notFoundErr: unknown
    try {
      await apiClient.get('/api/v1/workspaces/missing')
    } catch (err) {
      notFoundErr = err
    }
    const normalized404 = normalizeApiError(notFoundErr)
    assert.equal(normalized404.status, 404)
    assert.equal(normalized404.message, 'Workspace not found')

    let forbiddenErr: unknown
    try {
      await apiClient.get('/api/v1/workspaces/restricted')
    } catch (err) {
      forbiddenErr = err
    }
    const normalized403 = normalizeApiError(forbiddenErr)
    assert.equal(normalized403.status, 403)
    assert.equal(normalized403.message, 'Insufficient workspace permissions')
  })

  it('fetches workspace members from GET /api/v1/workspaces/{workspaceId}/members', async () => {
    apiClient.defaults.adapter = async (config) => {
      assert.equal(config.url, '/api/v1/workspaces/ws-1/members')
      assert.equal(config.headers.Authorization, 'Bearer valid-access-token')
      return makeAxiosResponse(config, 200, [
        {
          userId: 'u-1',
          fullName: 'Alex Rivera',
          email: 'alex@example.com',
          role: 'ADMIN',
          joinedAt: '2026-12-06T10:00:00Z',
        },
      ])
    }

    const res = await apiClient.get('/api/v1/workspaces/ws-1/members')
    assert.equal(res.status, 200)
    assert.equal(Array.isArray(res.data), true)
    assert.equal(res.data[0].fullName, 'Alex Rivera')
    assert.equal(res.data[0].role, 'ADMIN')
  })

  it('updates workspace details via PATCH /api/v1/workspaces/{workspaceId}', async () => {
    apiClient.defaults.adapter = async (config) => {
      assert.equal(config.method, 'patch')
      assert.equal(config.url, '/api/v1/workspaces/ws-1')
      const body = JSON.parse(config.data as string) as { name: string; description: string | null }
      assert.equal(body.name, 'Platform Core')
      assert.equal(body.description, 'Updated description')
      return makeAxiosResponse(config, 200, {
        id: 'ws-1',
        name: 'Platform Core',
        slug: 'platform-core',
        description: 'Updated description',
        role: 'ADMIN',
        createdAt: '2026-12-06T10:00:00Z',
        updatedAt: '2026-12-06T12:00:00Z',
      })
    }

    const res = await apiClient.patch('/api/v1/workspaces/ws-1', {
      name: 'Platform Core',
      description: 'Updated description',
    })
    assert.equal(res.status, 200)
    assert.equal(res.data.slug, 'platform-core')
  })

  it('deletes a workspace via DELETE /api/v1/workspaces/{workspaceId}', async () => {
    apiClient.defaults.adapter = async (config) => {
      assert.equal(config.method, 'delete')
      assert.equal(config.url, '/api/v1/workspaces/ws-1')
      return makeAxiosResponse(config, 204, null)
    }

    const res = await apiClient.delete('/api/v1/workspaces/ws-1')
    assert.equal(res.status, 204)
  })

  it('adds, updates role, removes members, and normalizes 409 final-admin conflict', async () => {
    apiClient.defaults.adapter = async (config) => {
      if (config.method === 'post' && config.url === '/api/v1/workspaces/ws-1/members') {
        const body = JSON.parse(config.data as string) as { email: string; role: string }
        assert.equal(body.email, 'sam@example.com')
        assert.equal(body.role, 'MAINTAINER')
        return makeAxiosResponse(config, 201, {
          userId: 'u-2',
          fullName: 'Sam Lee',
          email: 'sam@example.com',
          role: 'MAINTAINER',
          joinedAt: '2026-12-06T12:05:00Z',
        })
      }

      if (
        config.method === 'patch' &&
        config.url === '/api/v1/workspaces/ws-1/members/u-1/role'
      ) {
        throw makeAxiosError(config, 409, {
          error: 'conflict',
          message: 'Cannot demote the final workspace admin',
          details: {},
        })
      }

      if (config.method === 'delete' && config.url === '/api/v1/workspaces/ws-1/members/u-2') {
        return makeAxiosResponse(config, 204, null)
      }

      throw new Error(`Unexpected request: ${config.method} ${config.url}`)
    }

    const added = await apiClient.post('/api/v1/workspaces/ws-1/members', {
      email: 'sam@example.com',
      role: 'MAINTAINER',
    })
    assert.equal(added.status, 201)
    assert.equal(added.data.role, 'MAINTAINER')

    let conflictErr: unknown
    try {
      await apiClient.patch('/api/v1/workspaces/ws-1/members/u-1/role', { role: 'MEMBER' })
    } catch (err) {
      conflictErr = err
    }
    const normalizedConflict = normalizeApiError(conflictErr)
    assert.equal(normalizedConflict.status, 409)
    assert.equal(normalizedConflict.message, 'Cannot demote the final workspace admin')

    const removed = await apiClient.delete('/api/v1/workspaces/ws-1/members/u-2')
    assert.equal(removed.status, 204)
  })
})
