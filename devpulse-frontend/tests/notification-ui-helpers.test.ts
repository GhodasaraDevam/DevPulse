import assert from 'node:assert/strict'
import { describe, it } from 'node:test'
import { AxiosError, AxiosHeaders, type InternalAxiosRequestConfig } from 'axios'
import { buildNotificationListQueryParams } from '../src/features/notifications/api/notification-api.ts'
import {
  executeNotificationBellSelection,
  formatUnreadCountBadge,
  getNotificationPaginationState,
  getNotificationTypePresentation,
  isNotificationUnread,
  resolveNotificationTargetPath,
  shouldCloseNotificationDropdownOnKeyDown,
} from '../src/features/notifications/lib/notification-helpers.ts'

const WS_ID = '11111111-1111-1111-1111-111111111111'
const RES_ID = '22222222-2222-2222-2222-222222222222'

describe('notification UI helpers (Phase 16.7D2)', () => {
  it('maps all 4 notification types to labels and icons with safe fallback', () => {
    assert.deepEqual(getNotificationTypePresentation('ISSUE_ASSIGNED'), {
      label: 'Issue assigned',
      icon: 'user-check',
    })
    assert.deepEqual(getNotificationTypePresentation('ISSUE_COMMENTED'), {
      label: 'New comment',
      icon: 'message-square',
    })
    assert.deepEqual(getNotificationTypePresentation('SPRINT_STARTED'), {
      label: 'Sprint started',
      icon: 'play-circle',
    })
    assert.deepEqual(getNotificationTypePresentation('SPRINT_COMPLETED'), {
      label: 'Sprint completed',
      icon: 'check-circle-2',
    })
    assert.deepEqual(getNotificationTypePresentation('UNKNOWN_TYPE'), {
      label: 'Notification',
      icon: 'bell',
    })
  })

  it('formats unread count badge with zero hiding and 99+ capping', () => {
    assert.equal(formatUnreadCountBadge(undefined), null)
    assert.equal(formatUnreadCountBadge(null), null)
    assert.equal(formatUnreadCountBadge(0), null)
    assert.equal(formatUnreadCountBadge(-2), null)
    assert.equal(formatUnreadCountBadge(1), '1')
    assert.equal(formatUnreadCountBadge(99), '99')
    assert.equal(formatUnreadCountBadge(100), '99+')
    assert.equal(formatUnreadCountBadge(250), '99+')
  })

  it('detects read/unread state and builds All/Unread filter query params', () => {
    assert.equal(isNotificationUnread({ isRead: false }), true)
    assert.equal(isNotificationUnread({ isRead: true }), false)

    assert.deepEqual(buildNotificationListQueryParams({ page: 0, size: 20 }), {
      page: 0,
      size: 20,
    })
    assert.deepEqual(
      buildNotificationListQueryParams({ page: 0, size: 20, unreadOnly: true }),
      { page: 0, size: 20, unreadOnly: true },
    )
  })

  it('resolves valid issue and sprint destinations and falls back on missing/invalid references', () => {
    assert.equal(
      resolveNotificationTargetPath({
        workspaceId: WS_ID,
        resourceType: 'ISSUE',
        resourceId: RES_ID,
      }),
      `/workspaces/${WS_ID}/issues`,
    )
    assert.equal(
      resolveNotificationTargetPath({
        workspaceId: WS_ID,
        resourceType: 'SPRINT',
        resourceId: RES_ID,
      }),
      `/workspaces/${WS_ID}/sprints`,
    )
    assert.equal(
      resolveNotificationTargetPath({
        workspaceId: null,
        resourceType: 'ISSUE',
        resourceId: RES_ID,
      }),
      '/notifications',
    )
    assert.equal(
      resolveNotificationTargetPath({
        workspaceId: WS_ID,
        resourceType: 'ISSUE',
        resourceId: 'not-a-uuid',
      }),
      '/notifications',
    )
  })

  it('computes notification pagination boundaries and Escape key close behavior', () => {
    assert.deepEqual(
      getNotificationPaginationState({ page: 0, totalPages: 3, first: true, last: false }, false),
      { currentPage: 1, totalPages: 3, canGoPrevious: false, canGoNext: true },
    )
    assert.deepEqual(
      getNotificationPaginationState({ page: 2, totalPages: 3, first: false, last: true }, false),
      { currentPage: 3, totalPages: 3, canGoPrevious: true, canGoNext: false },
    )
    assert.deepEqual(
      getNotificationPaginationState({ page: 1, totalPages: 3, first: false, last: false }, true),
      { currentPage: 2, totalPages: 3, canGoPrevious: false, canGoNext: false },
    )

    assert.equal(shouldCloseNotificationDropdownOnKeyDown('Escape'), true)
    assert.equal(shouldCloseNotificationDropdownOnKeyDown('Enter'), false)
  })
})

describe('notification bell mark-as-read error feedback (Phase 16.8C1)', () => {
  it('surfaces normalized error feedback once and aborts navigation when mark-as-read fails', async () => {
    const errors: Array<string | null> = []
    const navigations: string[] = []

    const succeeded = await executeNotificationBellSelection({
      notification: {
        id: 'notif-1',
        isRead: false,
        workspaceId: WS_ID,
        resourceType: 'ISSUE',
        resourceId: RES_ID,
      },
      isPending: false,
      markAsRead: async () => {
        const config = { headers: new AxiosHeaders() } as InternalAxiosRequestConfig
        throw new AxiosError('Request failed with status code 500', 'ERR_BAD_RESPONSE', config, null, {
          status: 500,
          statusText: 'Internal Server Error',
          headers: {},
          config,
          data: { error: 'internal_error', message: 'Failed to mark notification as read' },
        })
      },
      onError: (msg) => errors.push(msg),
      onNavigate: (path) => navigations.push(path),
    })

    assert.equal(succeeded, false)
    assert.deepEqual(navigations, [])
    // Clears previous error (null), then sets exactly one error message (no duplicate error feedback)
    assert.deepEqual(errors, [null, 'Failed to mark notification as read'])
  })

  it('clears prior error and navigates when mark-as-read succeeds or notification is already read', async () => {
    const errors: Array<string | null> = []
    const navigations: string[] = []
    let markReadCalls = 0

    const unreadSuccess = await executeNotificationBellSelection({
      notification: {
        id: 'notif-2',
        isRead: false,
        workspaceId: WS_ID,
        resourceType: 'SPRINT',
        resourceId: RES_ID,
      },
      isPending: false,
      markAsRead: async () => {
        markReadCalls += 1
      },
      onError: (msg) => errors.push(msg),
      onNavigate: (path) => navigations.push(path),
    })

    assert.equal(unreadSuccess, true)
    assert.equal(markReadCalls, 1)
    assert.deepEqual(errors, [null])
    assert.deepEqual(navigations, [`/workspaces/${WS_ID}/sprints`])

    const readSuccess = await executeNotificationBellSelection({
      notification: {
        id: 'notif-3',
        isRead: true,
        workspaceId: WS_ID,
        resourceType: 'ISSUE',
        resourceId: RES_ID,
      },
      isPending: false,
      markAsRead: async () => {
        markReadCalls += 1
      },
      onError: (msg) => errors.push(msg),
      onNavigate: (path) => navigations.push(path),
    })

    assert.equal(readSuccess, true)
    assert.equal(markReadCalls, 1)
    assert.deepEqual(errors, [null, null])
    assert.deepEqual(navigations, [
      `/workspaces/${WS_ID}/sprints`,
      `/workspaces/${WS_ID}/issues`,
    ])
  })
})
