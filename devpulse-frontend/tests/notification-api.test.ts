import assert from 'node:assert/strict'
import { beforeEach, describe, it } from 'node:test'
import { AxiosError, type AxiosAdapter, type InternalAxiosRequestConfig } from 'axios'
import { apiClient, resetApiAuthState, setApiAccessToken } from '../src/api/client.ts'
import {
  buildNotificationListQueryParams,
  notificationApi,
} from '../src/features/notifications/api/notification-api.ts'
import {
  invalidateNotificationQueries,
  notificationKeys,
} from '../src/features/notifications/lib/notification-query-keys.ts'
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

describe('notifications API contract and query keys (Phase 16.7D1)', () => {
  const originalAdapter = apiClient.defaults.adapter

  beforeEach(() => {
    resetApiAuthState()
    apiClient.defaults.adapter = originalAdapter
    setApiAccessToken('valid-access-token')
  })

  it('normalizes notification list query params and omits undefined unreadOnly', () => {
    assert.deepEqual(buildNotificationListQueryParams(), { page: 0, size: 20 })
    assert.deepEqual(buildNotificationListQueryParams({ page: -3, size: 500 }), {
      page: 0,
      size: 100,
    })
    assert.deepEqual(buildNotificationListQueryParams({ page: 1, size: 0, unreadOnly: true }), {
      page: 1,
      size: 1,
      unreadOnly: true,
    })
    assert.deepEqual(buildNotificationListQueryParams({ unreadOnly: false }), {
      page: 0,
      size: 20,
      unreadOnly: false,
    })
  })

  it('lists notifications via GET /api/v1/notifications including empty and nullable fields', async () => {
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
            id: 'notif-1',
            workspaceId: null,
            notificationType: 'ISSUE_ASSIGNED',
            title: 'Issue assigned to you',
            message: 'You were assigned to PROJ-1',
            resourceType: 'ISSUE',
            resourceId: 'issue-1',
            isRead: false,
            readAt: null,
            createdAt: '2026-12-07T10:00:00Z',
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

    const page = await notificationApi.list({ unreadOnly: true })
    assert.equal(capturedMethod, 'get')
    assert.equal(capturedUrl, '/api/v1/notifications')
    assert.deepEqual(capturedParams, { page: 0, size: 20, unreadOnly: true })
    assert.equal(page.content.length, 1)
    assert.equal(page.content[0]!.workspaceId, null)
    assert.equal(page.content[0]!.readAt, null)
    assert.equal(page.content[0]!.isRead, false)

    // Empty page response
    apiClient.defaults.adapter = (async (config) =>
      makeAxiosResponse(config, 200, {
        content: [],
        page: 0,
        size: 20,
        totalElements: 0,
        totalPages: 0,
        first: true,
        last: true,
      })) as AxiosAdapter

    const emptyPage = await notificationApi.list()
    assert.deepEqual(emptyPage.content, [])
    assert.equal(emptyPage.totalElements, 0)
  })

  it('fetches unread count via GET /api/v1/notifications/unread-count', async () => {
    let capturedMethod: string | undefined
    let capturedUrl: string | undefined

    apiClient.defaults.adapter = (async (config) => {
      capturedMethod = config.method
      capturedUrl = config.url
      return makeAxiosResponse(config, 200, { unreadCount: 0 })
    }) as AxiosAdapter

    const res = await notificationApi.getUnreadCount()
    assert.equal(capturedMethod, 'get')
    assert.equal(capturedUrl, '/api/v1/notifications/unread-count')
    assert.deepEqual(res, { unreadCount: 0 })
  })

  it('marks one notification as read via PATCH /api/v1/notifications/{id}/read', async () => {
    let capturedMethod: string | undefined
    let capturedUrl: string | undefined

    apiClient.defaults.adapter = (async (config) => {
      capturedMethod = config.method
      capturedUrl = config.url
      return makeAxiosResponse(config, 200, {
        id: 'notif-1',
        workspaceId: 'ws-1',
        notificationType: 'ISSUE_COMMENTED',
        title: 'New comment on PROJ-1',
        message: 'A new comment was posted on PROJ-1',
        resourceType: 'ISSUE',
        resourceId: 'issue-1',
        isRead: true,
        readAt: '2026-12-07T10:05:00Z',
        createdAt: '2026-12-07T10:00:00Z',
      })
    }) as AxiosAdapter

    const updated = await notificationApi.markAsRead('notif-1')
    assert.equal(capturedMethod, 'patch')
    assert.equal(capturedUrl, '/api/v1/notifications/notif-1/read')
    assert.equal(updated.isRead, true)
    assert.equal(updated.readAt, '2026-12-07T10:05:00Z')
  })

  it('marks all notifications as read via PATCH /api/v1/notifications/read-all on 204', async () => {
    let capturedMethod: string | undefined
    let capturedUrl: string | undefined

    apiClient.defaults.adapter = (async (config) => {
      capturedMethod = config.method
      capturedUrl = config.url
      return makeAxiosResponse(config, 204, '')
    }) as AxiosAdapter

    await notificationApi.markAllAsRead()
    assert.equal(capturedMethod, 'patch')
    assert.equal(capturedUrl, '/api/v1/notifications/read-all')
  })

  it('normalizes 400 bad_request and 404 not_found notification errors', async () => {
    apiClient.defaults.adapter = (async (config) => {
      throw makeAxiosError(config, 404, {
        error: 'not_found',
        message: 'Notification not found',
      })
    }) as AxiosAdapter

    let err404: unknown
    try {
      await notificationApi.markAsRead('missing-id')
    } catch (e) {
      err404 = e
    }
    const normalized404 = normalizeApiError(err404)
    assert.equal(normalized404.status, 404)
    assert.equal(normalized404.code, 'not_found')
    assert.equal(normalized404.message, 'Notification not found')

    apiClient.defaults.adapter = (async (config) => {
      throw makeAxiosError(config, 400, {
        error: 'bad_request',
        message: 'Invalid request parameter',
      })
    }) as AxiosAdapter

    let err400: unknown
    try {
      await notificationApi.list()
    } catch (e) {
      err400 = e
    }
    const normalized400 = normalizeApiError(err400)
    assert.equal(normalized400.status, 400)
    assert.equal(normalized400.code, 'bad_request')
  })

  it('scopes notification query keys per userId and invalidates lists + unreadCount', async () => {
    const userId = 'user-1'
    const params = buildNotificationListQueryParams({ page: 0, size: 20, unreadOnly: true })

    assert.deepEqual(notificationKeys.all(userId), ['notifications', 'user-1'])
    assert.deepEqual(notificationKeys.lists(userId), ['notifications', 'user-1', 'list'])
    assert.deepEqual(notificationKeys.list(userId, params), [
      'notifications',
      'user-1',
      'list',
      { page: 0, size: 20, unreadOnly: true },
    ])
    assert.deepEqual(notificationKeys.unreadCount(userId), [
      'notifications',
      'user-1',
      'unread-count',
    ])

    const invalidated: Array<readonly unknown[]> = []
    await invalidateNotificationQueries(
      {
        invalidateQueries: ({ queryKey }) => {
          invalidated.push(queryKey)
        },
      },
      userId,
    )

    assert.deepEqual(invalidated, [
      ['notifications', 'user-1', 'list'],
      ['notifications', 'user-1', 'unread-count'],
    ])

    // Safely no-ops if userId is null/undefined
    const emptyInvalidated: Array<readonly unknown[]> = []
    await invalidateNotificationQueries(
      {
        invalidateQueries: ({ queryKey }) => {
          emptyInvalidated.push(queryKey)
        },
      },
      null,
    )
    assert.deepEqual(emptyInvalidated, [])
  })
})
