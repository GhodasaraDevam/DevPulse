import type { NormalizedNotificationListParams } from '../api/notification-api.ts'

export const notificationKeys = {
  all: (userId: string) => ['notifications', userId] as const,
  lists: (userId: string) => ['notifications', userId, 'list'] as const,
  list: (userId: string, params: NormalizedNotificationListParams) =>
    ['notifications', userId, 'list', params] as const,
  unreadCount: (userId: string) => ['notifications', userId, 'unread-count'] as const,
}

export interface NotificationQueryInvalidator {
  invalidateQueries: (filters: { queryKey: readonly unknown[] }) => Promise<void> | void
}

export async function invalidateNotificationQueries(
  invalidator: NotificationQueryInvalidator,
  userId: string | null | undefined,
): Promise<void> {
  if (!userId) {
    return
  }

  await Promise.all([
    invalidator.invalidateQueries({ queryKey: notificationKeys.lists(userId) }),
    invalidator.invalidateQueries({ queryKey: notificationKeys.unreadCount(userId) }),
  ])
}
