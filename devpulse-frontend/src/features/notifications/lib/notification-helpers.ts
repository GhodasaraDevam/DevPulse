import { normalizeApiError } from '../../../lib/api-error.ts'
import { isValidUuid } from '../../realtime/lib/workspace-event-contract.ts'
import type {
  NotificationPageResponse,
  NotificationResponse,
  NotificationType,
} from '../../../types/notification.ts'

export type NotificationIconKey =
  | 'user-check'
  | 'message-square'
  | 'play-circle'
  | 'check-circle-2'
  | 'bell'

export interface NotificationTypePresentation {
  label: string
  icon: NotificationIconKey
}

const NOTIFICATION_TYPE_MAP: Record<NotificationType, NotificationTypePresentation> = {
  ISSUE_ASSIGNED: { label: 'Issue assigned', icon: 'user-check' },
  ISSUE_COMMENTED: { label: 'New comment', icon: 'message-square' },
  SPRINT_STARTED: { label: 'Sprint started', icon: 'play-circle' },
  SPRINT_COMPLETED: { label: 'Sprint completed', icon: 'check-circle-2' },
}

export function getNotificationTypePresentation(
  type: NotificationType | (string & {}),
): NotificationTypePresentation {
  if (Object.prototype.hasOwnProperty.call(NOTIFICATION_TYPE_MAP, type)) {
    return NOTIFICATION_TYPE_MAP[type as NotificationType]
  }
  return { label: 'Notification', icon: 'bell' }
}

export function formatUnreadCountBadge(unreadCount: number | null | undefined): string | null {
  if (typeof unreadCount !== 'number' || Number.isNaN(unreadCount) || unreadCount <= 0) {
    return null
  }
  const whole = Math.floor(unreadCount)
  if (whole <= 0) {
    return null
  }
  return whole > 99 ? '99+' : String(whole)
}

export function isNotificationUnread(
  notification: Pick<NotificationResponse, 'isRead'>,
): boolean {
  return !notification.isRead
}

export function resolveNotificationTargetPath(
  notification: Pick<NotificationResponse, 'workspaceId' | 'resourceType' | 'resourceId'>,
): string {
  if (!isValidUuid(notification.workspaceId) || !isValidUuid(notification.resourceId)) {
    return '/notifications'
  }

  const workspaceId = notification.workspaceId.trim()
  if (notification.resourceType === 'ISSUE') {
    return `/workspaces/${workspaceId}/issues`
  }
  if (notification.resourceType === 'SPRINT') {
    return `/workspaces/${workspaceId}/sprints`
  }
  return '/notifications'
}

export interface NotificationPaginationState {
  currentPage: number
  totalPages: number
  canGoPrevious: boolean
  canGoNext: boolean
}

export function getNotificationPaginationState(
  pageData: Pick<NotificationPageResponse, 'page' | 'totalPages' | 'first' | 'last'> | undefined,
  isFetching: boolean,
): NotificationPaginationState {
  if (!pageData) {
    return {
      currentPage: 1,
      totalPages: 1,
      canGoPrevious: false,
      canGoNext: false,
    }
  }
  const totalPages = Math.max(pageData.totalPages, 1)
  return {
    currentPage: pageData.page + 1,
    totalPages,
    canGoPrevious: !pageData.first && pageData.page > 0 && !isFetching,
    canGoNext: !pageData.last && pageData.page + 1 < pageData.totalPages && !isFetching,
  }
}

export function shouldCloseNotificationDropdownOnKeyDown(key: string): boolean {
  return key === 'Escape'
}

export async function executeNotificationBellSelection(params: {
  notification: Pick<
    NotificationResponse,
    'id' | 'isRead' | 'workspaceId' | 'resourceType' | 'resourceId'
  >
  isPending: boolean
  markAsRead: (notificationId: string) => Promise<unknown>
  onError: (message: string | null) => void
  onNavigate: (targetPath: string) => void
}): Promise<boolean> {
  const { notification, isPending, markAsRead, onError, onNavigate } = params
  const targetPath = resolveNotificationTargetPath(notification)
  onError(null)
  if (isNotificationUnread(notification)) {
    if (isPending) return false
    try {
      await markAsRead(notification.id)
    } catch (error) {
      onError(normalizeApiError(error).message)
      return false
    }
  }
  onNavigate(targetPath)
  return true
}
