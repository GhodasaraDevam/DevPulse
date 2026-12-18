import type {
  NotificationResourceType,
  NotificationResponse,
  NotificationType,
} from '../../../types/notification.ts'
import {
  isValidIsoTimestamp,
  isValidUuid,
} from './workspace-event-contract.ts'

const SUPPORTED_NOTIFICATION_TYPES = new Set<NotificationType>([
  'ISSUE_ASSIGNED',
  'ISSUE_COMMENTED',
  'SPRINT_STARTED',
  'SPRINT_COMPLETED',
])

const SUPPORTED_RESOURCE_TYPES = new Set<NotificationResourceType>([
  'ISSUE',
  'SPRINT',
])

export function parseRealtimeNotificationMessage(
  rawBody: string,
): NotificationResponse | null {
  if (!rawBody) {
    return null
  }

  let parsed: unknown
  try {
    parsed = JSON.parse(rawBody)
  } catch {
    return null
  }

  if (typeof parsed !== 'object' || parsed === null || Array.isArray(parsed)) {
    return null
  }

  const candidate = parsed as Record<string, unknown>
  const {
    id,
    workspaceId,
    notificationType,
    title,
    message,
    resourceType,
    resourceId,
    isRead,
    readAt,
    createdAt,
  } = candidate

  if (!isValidUuid(id)) {
    return null
  }

  let normalizedWorkspaceId: string | null = null
  if (workspaceId !== null && workspaceId !== undefined) {
    if (!isValidUuid(workspaceId)) {
      return null
    }
    normalizedWorkspaceId = workspaceId.trim()
  }

  if (
    typeof notificationType !== 'string' ||
    !SUPPORTED_NOTIFICATION_TYPES.has(notificationType as NotificationType)
  ) {
    return null
  }

  if (typeof title !== 'string' || title.trim().length === 0) {
    return null
  }

  if (typeof message !== 'string' || message.trim().length === 0) {
    return null
  }

  if (
    typeof resourceType !== 'string' ||
    !SUPPORTED_RESOURCE_TYPES.has(resourceType as NotificationResourceType)
  ) {
    return null
  }

  if (!isValidUuid(resourceId)) {
    return null
  }

  if (typeof isRead !== 'boolean') {
    return null
  }

  let normalizedReadAt: string | null = null
  if (readAt !== null && readAt !== undefined) {
    if (!isValidIsoTimestamp(readAt)) {
      return null
    }
    normalizedReadAt = readAt.trim()
  }

  if (!isValidIsoTimestamp(createdAt)) {
    return null
  }

  return {
    id: id.trim(),
    workspaceId: normalizedWorkspaceId,
    notificationType: notificationType as NotificationType,
    title: title.trim(),
    message: message.trim(),
    resourceType: resourceType as NotificationResourceType,
    resourceId: resourceId.trim(),
    isRead,
    readAt: normalizedReadAt,
    createdAt: createdAt.trim(),
  }
}
