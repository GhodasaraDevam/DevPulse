import assert from 'node:assert/strict'
import { beforeEach, describe, it } from 'node:test'
import { AxiosError, type AxiosAdapter, type InternalAxiosRequestConfig } from 'axios'
import { apiClient, resetApiAuthState, setApiAccessToken } from '../src/api/client.ts'
import {
  buildCreateCommentPayload,
  buildUpdateCommentPayload,
  isCommentEdited,
  ISSUE_COMMENT_MAX_LENGTH,
  validateCommentContent,
} from '../src/features/issues/lib/issue-comment-helpers.ts'
import { normalizeApiError } from '../src/lib/api-error.ts'
import type { IssueActivityListParams, IssueCommentListParams } from '../src/types/issue.ts'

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

function serializeCommentParams(params: IssueCommentListParams = {}): { page: number; size: number } {
  return {
    page: Math.max(params.page ?? 0, 0),
    size: Math.min(Math.max(params.size ?? 20, 1), 100),
  }
}

function serializeActivityParams(params: IssueActivityListParams = {}): Record<string, string | number> {
  const query: Record<string, string | number> = {
    page: Math.max(params.page ?? 0, 0),
    size: Math.min(Math.max(params.size ?? 20, 1), 100),
  }
  if (params.activityType) query.activityType = params.activityType
  if (params.actorId?.trim()) query.actorId = params.actorId.trim()
  return query
}

describe('issue comments API contract via apiClient', () => {
  const originalAdapter = apiClient.defaults.adapter

  beforeEach(() => {
    resetApiAuthState()
    apiClient.defaults.adapter = originalAdapter
    setApiAccessToken('valid-access-token')
  })

  it('lists comments via GET .../comments with pagination params', async () => {
    let capturedMethod: string | undefined
    let capturedUrl: string | undefined
    let capturedParams: unknown

    apiClient.defaults.adapter = (async (config) => {
      capturedMethod = config.method
      capturedUrl = config.url
      capturedParams = config.params
      return makeAxiosResponse(config, 200, {
        content: [
          {
            id: 'c-1',
            issueId: 'issue-1',
            authorId: 'u-1',
            authorName: 'Alice Johnson',
            authorEmail: 'alice@devpulse.local',
            content: 'Investigating this now.',
            createdAt: '2026-12-06T10:00:00Z',
            updatedAt: '2026-12-06T10:00:00Z',
          },
        ],
        page: 0,
        size: 20,
        totalElements: 1,
        totalPages: 1,
        first: true,
        last: true,
      })
    }) as AxiosAdapter

    const res = await apiClient.get(
      '/api/v1/workspaces/ws-1/projects/proj-1/issues/issue-1/comments',
      { params: serializeCommentParams({ page: 0, size: 20 }) },
    )

    assert.equal(capturedMethod, 'get')
    assert.equal(
      capturedUrl,
      '/api/v1/workspaces/ws-1/projects/proj-1/issues/issue-1/comments',
    )
    assert.deepEqual(capturedParams, { page: 0, size: 20 })
    assert.equal(res.status, 200)
    assert.equal(res.data.content[0].authorName, 'Alice Johnson')
  })

  it('creates a comment via POST .../comments', async () => {
    let capturedMethod: string | undefined
    let capturedUrl: string | undefined
    let capturedBody: Record<string, unknown> | undefined

    apiClient.defaults.adapter = (async (config) => {
      capturedMethod = config.method
      capturedUrl = config.url
      capturedBody = JSON.parse(config.data as string) as Record<string, unknown>
      return makeAxiosResponse(config, 201, {
        id: 'c-2',
        issueId: 'issue-1',
        authorId: 'u-1',
        authorName: 'Alice Johnson',
        authorEmail: 'alice@devpulse.local',
        content: 'Root cause confirmed.',
        createdAt: '2026-12-06T10:05:00Z',
        updatedAt: '2026-12-06T10:05:00Z',
      })
    }) as AxiosAdapter

    const res = await apiClient.post(
      '/api/v1/workspaces/ws-1/projects/proj-1/issues/issue-1/comments',
      buildCreateCommentPayload('  Root cause confirmed.  '),
    )

    assert.equal(capturedMethod, 'post')
    assert.equal(
      capturedUrl,
      '/api/v1/workspaces/ws-1/projects/proj-1/issues/issue-1/comments',
    )
    assert.deepEqual(capturedBody, { content: 'Root cause confirmed.' })
    assert.equal(res.status, 201)
  })

  it('updates a comment via PATCH .../comments/{commentId}', async () => {
    let capturedMethod: string | undefined
    let capturedUrl: string | undefined
    let capturedBody: Record<string, unknown> | undefined

    apiClient.defaults.adapter = (async (config) => {
      capturedMethod = config.method
      capturedUrl = config.url
      capturedBody = JSON.parse(config.data as string) as Record<string, unknown>
      return makeAxiosResponse(config, 200, {
        id: 'c-2',
        issueId: 'issue-1',
        authorId: 'u-1',
        authorName: 'Alice Johnson',
        authorEmail: 'alice@devpulse.local',
        content: 'Updated comment',
        createdAt: '2026-12-06T10:05:00Z',
        updatedAt: '2026-12-06T10:10:00Z',
      })
    }) as AxiosAdapter

    const res = await apiClient.patch(
      '/api/v1/workspaces/ws-1/projects/proj-1/issues/issue-1/comments/c-2',
      buildUpdateCommentPayload('  Updated comment  '),
    )

    assert.equal(capturedMethod, 'patch')
    assert.equal(
      capturedUrl,
      '/api/v1/workspaces/ws-1/projects/proj-1/issues/issue-1/comments/c-2',
    )
    assert.deepEqual(capturedBody, { content: 'Updated comment' })
    assert.equal(res.status, 200)
  })

  it('deletes a comment via DELETE .../comments/{commentId} and resolves on 204', async () => {
    let capturedMethod: string | undefined
    let capturedUrl: string | undefined

    apiClient.defaults.adapter = (async (config) => {
      capturedMethod = config.method
      capturedUrl = config.url
      return makeAxiosResponse(config, 204, null)
    }) as AxiosAdapter

    const res = await apiClient.delete(
      '/api/v1/workspaces/ws-1/projects/proj-1/issues/issue-1/comments/c-2',
    )

    assert.equal(capturedMethod, 'delete')
    assert.equal(
      capturedUrl,
      '/api/v1/workspaces/ws-1/projects/proj-1/issues/issue-1/comments/c-2',
    )
    assert.equal(res.status, 204)
  })

  it('normalizes 400, 403, 404, and network errors on comments', async () => {
    apiClient.defaults.adapter = (async (config) => {
      if (config.url?.endsWith('/forbidden')) {
        throw makeAxiosError(config, 403, {
          error: 'forbidden',
          message: 'Only the comment author can edit this comment',
          details: {},
        })
      }
      if (config.url?.endsWith('/missing')) {
        throw makeAxiosError(config, 404, {
          error: 'not_found',
          message: 'Comment not found',
          details: {},
        })
      }
      if (config.url?.endsWith('/network')) {
        throw new AxiosError('Network Error', 'ERR_NETWORK', config)
      }
      throw makeAxiosError(config, 400, {
        error: 'validation_error',
        message: 'Request validation failed',
        details: { content: 'Comment content is required' },
      })
    }) as AxiosAdapter

    let err400: unknown
    try {
      await apiClient.post('/api/v1/workspaces/ws-1/projects/proj-1/issues/issue-1/comments', {
        content: '',
      })
    } catch (e) {
      err400 = e
    }
    const n400 = normalizeApiError(err400)
    assert.equal(n400.status, 400)
    assert.equal(n400.fieldErrors.content, 'Comment content is required')

    let err403: unknown
    try {
      await apiClient.patch(
        '/api/v1/workspaces/ws-1/projects/proj-1/issues/issue-1/comments/forbidden',
        { content: 'x' },
      )
    } catch (e) {
      err403 = e
    }
    const n403 = normalizeApiError(err403)
    assert.equal(n403.status, 403)
    assert.equal(n403.message, 'Only the comment author can edit this comment')

    let err404: unknown
    try {
      await apiClient.delete(
        '/api/v1/workspaces/ws-1/projects/proj-1/issues/issue-1/comments/missing',
      )
    } catch (e) {
      err404 = e
    }
    const n404 = normalizeApiError(err404)
    assert.equal(n404.status, 404)
    assert.equal(n404.message, 'Comment not found')

    let errNet: unknown
    try {
      await apiClient.get('/api/v1/workspaces/ws-1/projects/proj-1/issues/issue-1/comments/network')
    } catch (e) {
      errNet = e
    }
    const nNet = normalizeApiError(errNet)
    assert.equal(nNet.status, null)
    assert.equal(nNet.code, 'network_error')
  })
})

describe('issue activities API contract via apiClient', () => {
  const originalAdapter = apiClient.defaults.adapter

  beforeEach(() => {
    resetApiAuthState()
    apiClient.defaults.adapter = originalAdapter
    setApiAccessToken('valid-access-token')
  })

  it('lists activities via GET .../activities with filters and pagination', async () => {
    let capturedMethod: string | undefined
    let capturedUrl: string | undefined
    let capturedParams: unknown

    apiClient.defaults.adapter = (async (config) => {
      capturedMethod = config.method
      capturedUrl = config.url
      capturedParams = config.params
      return makeAxiosResponse(config, 200, {
        content: [],
        page: 1,
        size: 50,
        totalElements: 0,
        totalPages: 0,
        first: false,
        last: true,
      })
    }) as AxiosAdapter

    const res = await apiClient.get(
      '/api/v1/workspaces/ws-1/projects/proj-1/issues/issue-1/activities',
      {
        params: serializeActivityParams({
          activityType: 'STATUS_CHANGED',
          actorId: 'u-1',
          page: 1,
          size: 50,
        }),
      },
    )

    assert.equal(capturedMethod, 'get')
    assert.equal(
      capturedUrl,
      '/api/v1/workspaces/ws-1/projects/proj-1/issues/issue-1/activities',
    )
    assert.deepEqual(capturedParams, {
      page: 1,
      size: 50,
      activityType: 'STATUS_CHANGED',
      actorId: 'u-1',
    })
    assert.equal(res.status, 200)
    assert.deepEqual(res.data.content, [])
  })

  it('normalizes 404 on activities endpoint', async () => {
    apiClient.defaults.adapter = (async (config) => {
      throw makeAxiosError(config, 404, {
        error: 'not_found',
        message: 'Issue not found',
        details: {},
      })
    }) as AxiosAdapter

    let err404: unknown
    try {
      await apiClient.get('/api/v1/workspaces/ws-1/projects/proj-1/issues/missing/activities')
    } catch (e) {
      err404 = e
    }
    const normalized = normalizeApiError(err404)
    assert.equal(normalized.status, 404)
    assert.equal(normalized.code, 'not_found')
  })
})

describe('issue comment helpers', () => {
  it('validates empty, whitespace-only, valid, max-length, and over-limit content', () => {
    assert.equal(validateCommentContent(''), 'Comment content is required')
    assert.equal(validateCommentContent('   \n\t  '), 'Comment content is required')
    assert.equal(validateCommentContent('Looks good to me'), null)
    assert.equal(validateCommentContent('a'.repeat(ISSUE_COMMENT_MAX_LENGTH)), null)
    assert.equal(
      validateCommentContent('a'.repeat(ISSUE_COMMENT_MAX_LENGTH + 1)),
      'Comment content must not exceed 10000 characters',
    )
  })

  it('trims payloads and detects edited state from timestamps', () => {
    assert.deepEqual(buildCreateCommentPayload('  Hello world  '), { content: 'Hello world' })
    assert.deepEqual(buildUpdateCommentPayload('  Edited text  '), { content: 'Edited text' })

    assert.equal(
      isCommentEdited({
        createdAt: '2026-12-06T10:00:00Z',
        updatedAt: '2026-12-06T10:00:00Z',
      }),
      false,
    )
    assert.equal(
      isCommentEdited({
        createdAt: '2026-12-06T10:00:00Z',
        updatedAt: '2026-12-06T10:05:00Z',
      }),
      true,
    )
  })
})
