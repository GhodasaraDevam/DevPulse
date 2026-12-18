import { apiClient } from '../../../api/client.ts'
import type {
  NotificationListParams,
  NotificationPageResponse,
  NotificationResponse,
  UnreadCountResponse,
} from '../../../types/notification.ts'

const DEFAULT_PAGE = 0
const DEFAULT_SIZE = 20
const MAX_SIZE = 100

export interface NormalizedNotificationListParams {
  page: number
  size: number
  unreadOnly?: boolean
}

export function buildNotificationListQueryParams(
  params: NotificationListParams = {},
): NormalizedNotificationListParams {
  const safePage = Math.max(params.page ?? DEFAULT_PAGE, 0)
  const safeSize = Math.min(Math.max(params.size ?? DEFAULT_SIZE, 1), MAX_SIZE)

  const query: NormalizedNotificationListParams = {
    page: safePage,
    size: safeSize,
  }

  if (typeof params.unreadOnly === 'boolean') {
    query.unreadOnly = params.unreadOnly
  }

  return query
}

export const notificationApi = {
  async list(params: NotificationListParams = {}): Promise<NotificationPageResponse> {
    const response = await apiClient.get<NotificationPageResponse>('/api/v1/notifications', {
      params: buildNotificationListQueryParams(params),
    })
    return response.data
  },

  async getUnreadCount(): Promise<UnreadCountResponse> {
    const response = await apiClient.get<UnreadCountResponse>(
      '/api/v1/notifications/unread-count',
    )
    return response.data
  },

  async markAsRead(notificationId: string): Promise<NotificationResponse> {
    const response = await apiClient.patch<NotificationResponse>(
      `/api/v1/notifications/${notificationId}/read`,
    )
    return response.data
  },

  async markAllAsRead(): Promise<void> {
    await apiClient.patch('/api/v1/notifications/read-all')
  },
}
