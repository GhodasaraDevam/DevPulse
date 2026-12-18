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

describe('project listing and creation API contract via apiClient', () => {
  const originalAdapter = apiClient.defaults.adapter

  beforeEach(() => {
    resetApiAuthState()
    apiClient.defaults.adapter = originalAdapter
    setApiAccessToken('valid-access-token')
  })

  it('fetches paginated projects from GET /api/v1/workspaces/{workspaceId}/projects', async () => {
    let capturedUrl: string | undefined
    let capturedParams: unknown
    let capturedAuth: string | undefined

    apiClient.defaults.adapter = (async (config) => {
      capturedUrl = config.url
      capturedParams = config.params
      capturedAuth = config.headers.Authorization as string | undefined
      return makeAxiosResponse(config, 200, {
        content: [
          {
            id: 'proj-1',
            workspaceId: 'ws-1',
            name: 'Authentication Service',
            projectKey: 'AUTH',
            description: 'JWT and refresh token service',
            status: 'PLANNED',
            createdBy: 'u-1',
            createdAt: '2026-12-06T10:00:00Z',
            updatedAt: '2026-12-06T10:00:00Z',
          },
        ],
        page: 1,
        size: 20,
        totalElements: 21,
        totalPages: 2,
        first: false,
        last: true,
      })
    }) as AxiosAdapter

    const res = await apiClient.get('/api/v1/workspaces/ws-1/projects', {
      params: { page: 1, size: 20, sort: 'createdAt,DESC' },
    })

    assert.equal(capturedUrl, '/api/v1/workspaces/ws-1/projects')
    assert.deepEqual(capturedParams, { page: 1, size: 20, sort: 'createdAt,DESC' })
    assert.equal(capturedAuth, 'Bearer valid-access-token')
    assert.equal(res.status, 200)
    assert.equal(res.data.content.length, 1)
    assert.equal(res.data.content[0].projectKey, 'AUTH')
    assert.equal(res.data.content[0].status, 'PLANNED')
    assert.equal(res.data.totalPages, 2)
    assert.equal(res.data.last, true)
  })

  it('creates a project via POST /api/v1/workspaces/{workspaceId}/projects', async () => {
    let capturedBody: Record<string, unknown> | undefined

    apiClient.defaults.adapter = (async (config) => {
      assert.equal(config.method, 'post')
      assert.equal(config.url, '/api/v1/workspaces/ws-1/projects')
      capturedBody = JSON.parse(config.data as string) as Record<string, unknown>
      return makeAxiosResponse(config, 201, {
        id: 'proj-2',
        workspaceId: 'ws-1',
        name: 'Core API',
        projectKey: 'CORE',
        description: 'Primary backend',
        status: 'PLANNED',
        createdBy: 'u-1',
        createdAt: '2026-12-06T12:00:00Z',
        updatedAt: '2026-12-06T12:00:00Z',
      })
    }) as AxiosAdapter

    const res = await apiClient.post('/api/v1/workspaces/ws-1/projects', {
      name: 'Core API',
      projectKey: 'core',
      description: 'Primary backend',
    })

    assert.deepEqual(capturedBody, {
      name: 'Core API',
      projectKey: 'core',
      description: 'Primary backend',
    })
    assert.equal(res.status, 201)
    assert.equal(res.data.projectKey, 'CORE')
    assert.equal(res.data.status, 'PLANNED')
  })

  it('normalizes 400 validation errors, 409 duplicate key conflict, and 403 forbidden', async () => {
    apiClient.defaults.adapter = (async (config) => {
      const body = JSON.parse(config.data as string) as { projectKey?: string }
      if (body.projectKey === '!') {
        throw makeAxiosError(config, 400, {
          error: 'validation_error',
          message: 'Request validation failed',
          details: {
            projectKey: 'Project key may only contain letters, numbers, and hyphens',
          },
        })
      }
      if (body.projectKey === 'DUP') {
        throw makeAxiosError(config, 409, {
          error: 'conflict',
          message: 'Project key already exists in this workspace',
          details: {},
        })
      }
      throw makeAxiosError(config, 403, {
        error: 'forbidden',
        message: 'Insufficient workspace permissions',
        details: {},
      })
    }) as AxiosAdapter

    let err400: unknown
    try {
      await apiClient.post('/api/v1/workspaces/ws-1/projects', { name: 'Bad', projectKey: '!' })
    } catch (e) {
      err400 = e
    }
    const normalized400 = normalizeApiError(err400)
    assert.equal(normalized400.status, 400)
    assert.equal(normalized400.code, 'validation_error')
    assert.equal(
      normalized400.fieldErrors.projectKey,
      'Project key may only contain letters, numbers, and hyphens',
    )

    let err409: unknown
    try {
      await apiClient.post('/api/v1/workspaces/ws-1/projects', { name: 'Dup', projectKey: 'DUP' })
    } catch (e) {
      err409 = e
    }
    const normalized409 = normalizeApiError(err409)
    assert.equal(normalized409.status, 409)
    assert.equal(normalized409.code, 'conflict')
    assert.equal(normalized409.message, 'Project key already exists in this workspace')

    let err403: unknown
    try {
      await apiClient.post('/api/v1/workspaces/ws-1/projects', { name: 'Mem', projectKey: 'MEM' })
    } catch (e) {
      err403 = e
    }
    const normalized403 = normalizeApiError(err403)
    assert.equal(normalized403.status, 403)
    assert.equal(normalized403.message, 'Insufficient workspace permissions')
  })
})

describe('project detail, update, and status change API contract via apiClient', () => {
  const originalAdapter = apiClient.defaults.adapter

  beforeEach(() => {
    resetApiAuthState()
    apiClient.defaults.adapter = originalAdapter
    setApiAccessToken('valid-access-token')
  })

  it('fetches project details from GET /api/v1/workspaces/{workspaceId}/projects/{projectId}', async () => {
    let capturedMethod: string | undefined
    let capturedUrl: string | undefined
    let capturedAuth: string | undefined

    apiClient.defaults.adapter = (async (config) => {
      capturedMethod = config.method
      capturedUrl = config.url
      capturedAuth = config.headers.Authorization as string | undefined
      return makeAxiosResponse(config, 200, {
        id: 'proj-1',
        workspaceId: 'ws-1',
        name: 'Authentication Service',
        projectKey: 'AUTH',
        description: 'JWT and refresh token service',
        status: 'ACTIVE',
        createdBy: 'u-1',
        createdAt: '2026-12-06T10:00:00Z',
        updatedAt: '2026-12-06T11:30:00Z',
      })
    }) as AxiosAdapter

    const res = await apiClient.get('/api/v1/workspaces/ws-1/projects/proj-1')

    assert.equal(capturedMethod, 'get')
    assert.equal(capturedUrl, '/api/v1/workspaces/ws-1/projects/proj-1')
    assert.equal(capturedAuth, 'Bearer valid-access-token')
    assert.equal(res.status, 200)
    assert.equal(res.data.id, 'proj-1')
    assert.equal(res.data.projectKey, 'AUTH')
    assert.equal(res.data.status, 'ACTIVE')
  })

  it('updates project name and description via PATCH /api/v1/workspaces/{workspaceId}/projects/{projectId}', async () => {
    let capturedMethod: string | undefined
    let capturedUrl: string | undefined
    let capturedBody: Record<string, unknown> | undefined

    apiClient.defaults.adapter = (async (config) => {
      capturedMethod = config.method
      capturedUrl = config.url
      capturedBody = JSON.parse(config.data as string) as Record<string, unknown>
      return makeAxiosResponse(config, 200, {
        id: 'proj-1',
        workspaceId: 'ws-1',
        name: 'Auth & Identity Service',
        projectKey: 'AUTH',
        description: 'Updated description',
        status: 'PLANNED',
        createdBy: 'u-1',
        createdAt: '2026-12-06T10:00:00Z',
        updatedAt: '2026-12-06T12:15:00Z',
      })
    }) as AxiosAdapter

    const res = await apiClient.patch('/api/v1/workspaces/ws-1/projects/proj-1', {
      name: 'Auth & Identity Service',
      description: 'Updated description',
    })

    assert.equal(capturedMethod, 'patch')
    assert.equal(capturedUrl, '/api/v1/workspaces/ws-1/projects/proj-1')
    assert.deepEqual(capturedBody, {
      name: 'Auth & Identity Service',
      description: 'Updated description',
    })
    assert.equal('projectKey' in capturedBody!, false)
    assert.equal(res.status, 200)
    assert.equal(res.data.name, 'Auth & Identity Service')
    assert.equal(res.data.description, 'Updated description')
  })

  it('updates project status via PATCH /api/v1/workspaces/{workspaceId}/projects/{projectId}/status', async () => {
    let capturedMethod: string | undefined
    let capturedUrl: string | undefined
    let capturedBody: Record<string, unknown> | undefined

    apiClient.defaults.adapter = (async (config) => {
      capturedMethod = config.method
      capturedUrl = config.url
      capturedBody = JSON.parse(config.data as string) as Record<string, unknown>
      return makeAxiosResponse(config, 200, {
        id: 'proj-1',
        workspaceId: 'ws-1',
        name: 'Authentication Service',
        projectKey: 'AUTH',
        description: 'JWT and refresh token service',
        status: 'ACTIVE',
        createdBy: 'u-1',
        createdAt: '2026-12-06T10:00:00Z',
        updatedAt: '2026-12-06T12:30:00Z',
      })
    }) as AxiosAdapter

    const res = await apiClient.patch('/api/v1/workspaces/ws-1/projects/proj-1/status', {
      status: 'ACTIVE',
    })

    assert.equal(capturedMethod, 'patch')
    assert.equal(capturedUrl, '/api/v1/workspaces/ws-1/projects/proj-1/status')
    assert.deepEqual(capturedBody, { status: 'ACTIVE' })
    assert.equal(res.status, 200)
    assert.equal(res.data.status, 'ACTIVE')
  })

  it('normalizes 404 not found, 400 validation/invalid status, and 403 forbidden errors', async () => {
    apiClient.defaults.adapter = (async (config) => {
      if (config.method === 'get' && config.url?.endsWith('/missing')) {
        throw makeAxiosError(config, 404, {
          error: 'not_found',
          message: 'Project not found',
          details: {},
        })
      }
      if (config.method === 'patch' && config.url?.endsWith('/status')) {
        const body = JSON.parse(config.data as string) as { status?: string }
        if (body.status === 'INVALID') {
          throw makeAxiosError(config, 400, {
            error: 'bad_request',
            message: 'Invalid request payload or parameter',
            details: {},
          })
        }
        throw makeAxiosError(config, 403, {
          error: 'forbidden',
          message: 'Insufficient workspace permissions',
          details: {},
        })
      }
      throw makeAxiosError(config, 400, {
        error: 'validation_error',
        message: 'Request validation failed',
        details: {
          name: 'Project name must be between 2 and 150 characters',
        },
      })
    }) as AxiosAdapter

    let err404: unknown
    try {
      await apiClient.get('/api/v1/workspaces/ws-1/projects/missing')
    } catch (e) {
      err404 = e
    }
    const normalized404 = normalizeApiError(err404)
    assert.equal(normalized404.status, 404)
    assert.equal(normalized404.code, 'not_found')
    assert.equal(normalized404.message, 'Project not found')

    let err400Status: unknown
    try {
      await apiClient.patch('/api/v1/workspaces/ws-1/projects/proj-1/status', {
        status: 'INVALID',
      })
    } catch (e) {
      err400Status = e
    }
    const normalized400Status = normalizeApiError(err400Status)
    assert.equal(normalized400Status.status, 400)
    assert.equal(normalized400Status.code, 'bad_request')

    let err403: unknown
    try {
      await apiClient.patch('/api/v1/workspaces/ws-1/projects/proj-1/status', {
        status: 'ARCHIVED',
      })
    } catch (e) {
      err403 = e
    }
    const normalized403 = normalizeApiError(err403)
    assert.equal(normalized403.status, 403)
    assert.equal(normalized403.message, 'Insufficient workspace permissions')

    let err400Update: unknown
    try {
      await apiClient.patch('/api/v1/workspaces/ws-1/projects/proj-1', { name: 'A' })
    } catch (e) {
      err400Update = e
    }
    const normalized400Update = normalizeApiError(err400Update)
    assert.equal(normalized400Update.status, 400)
    assert.equal(normalized400Update.code, 'validation_error')
    assert.equal(
      normalized400Update.fieldErrors.name,
      'Project name must be between 2 and 150 characters',
    )
  })
})

describe('project deletion API contract via apiClient', () => {
  const originalAdapter = apiClient.defaults.adapter

  beforeEach(() => {
    resetApiAuthState()
    apiClient.defaults.adapter = originalAdapter
    setApiAccessToken('valid-access-token')
  })

  it('deletes a project via DELETE /api/v1/workspaces/{workspaceId}/projects/{projectId} and resolves on 204', async () => {
    let capturedMethod: string | undefined
    let capturedUrl: string | undefined
    let capturedAuth: string | undefined

    apiClient.defaults.adapter = (async (config) => {
      capturedMethod = config.method
      capturedUrl = config.url
      capturedAuth = config.headers.Authorization as string | undefined
      return makeAxiosResponse(config, 204, null)
    }) as AxiosAdapter

    const res = await apiClient.delete('/api/v1/workspaces/ws-1/projects/proj-1')

    assert.equal(capturedMethod, 'delete')
    assert.equal(capturedUrl, '/api/v1/workspaces/ws-1/projects/proj-1')
    assert.equal(capturedAuth, 'Bearer valid-access-token')
    assert.equal(res.status, 204)
  })

  it('normalizes 403 forbidden, 404 not found, and 400 bad request on DELETE', async () => {
    apiClient.defaults.adapter = (async (config) => {
      if (config.url?.endsWith('/member-denied')) {
        throw makeAxiosError(config, 403, {
          error: 'forbidden',
          message: 'Insufficient workspace permissions',
          details: {},
        })
      }
      if (config.url?.endsWith('/missing')) {
        throw makeAxiosError(config, 404, {
          error: 'not_found',
          message: 'Project not found',
          details: {},
        })
      }
      throw makeAxiosError(config, 400, {
        error: 'bad_request',
        message: 'Invalid request payload or parameter',
        details: {},
      })
    }) as AxiosAdapter

    let err403: unknown
    try {
      await apiClient.delete('/api/v1/workspaces/ws-1/projects/member-denied')
    } catch (e) {
      err403 = e
    }
    const normalized403 = normalizeApiError(err403)
    assert.equal(normalized403.status, 403)
    assert.equal(normalized403.code, 'forbidden')
    assert.equal(normalized403.message, 'Insufficient workspace permissions')

    let err404: unknown
    try {
      await apiClient.delete('/api/v1/workspaces/ws-1/projects/missing')
    } catch (e) {
      err404 = e
    }
    const normalized404 = normalizeApiError(err404)
    assert.equal(normalized404.status, 404)
    assert.equal(normalized404.code, 'not_found')
    assert.equal(normalized404.message, 'Project not found')

    let err400: unknown
    try {
      await apiClient.delete('/api/v1/workspaces/ws-1/projects/not-a-uuid')
    } catch (e) {
      err400 = e
    }
    const normalized400 = normalizeApiError(err400)
    assert.equal(normalized400.status, 400)
    assert.equal(normalized400.code, 'bad_request')
  })
})
