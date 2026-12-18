import {
  invalidateNotificationQueries,
  type NotificationQueryInvalidator,
} from '../../notifications/lib/notification-query-keys.ts'
import { EventDeduplicator } from './event-deduplicator.ts'
import { parseRealtimeNotificationMessage } from './notification-message-contract.ts'

export const USER_NOTIFICATIONS_DESTINATION = '/user/queue/notifications'

export async function processRealtimeNotificationMessage(
  rawBody: string,
  expectedUserId: string,
  isSessionActive: () => boolean,
  deduplicator: EventDeduplicator,
  invalidator: NotificationQueryInvalidator,
): Promise<boolean> {
  if (!expectedUserId || !isSessionActive()) {
    return false
  }

  const notification = parseRealtimeNotificationMessage(rawBody)
  if (!notification) {
    return false
  }

  if (!deduplicator.shouldProcess(notification.id)) {
    return false
  }

  if (!isSessionActive()) {
    return false
  }

  await invalidateNotificationQueries(invalidator, expectedUserId)
  return true
}
