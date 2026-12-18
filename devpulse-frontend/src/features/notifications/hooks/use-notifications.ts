import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import axios from 'axios'
import { useAuth } from '@/features/auth/hooks/use-auth'
import {
  buildNotificationListQueryParams,
  notificationApi,
} from '@/features/notifications/api/notification-api'
import {
  invalidateNotificationQueries,
  notificationKeys,
} from '@/features/notifications/lib/notification-query-keys'
import type {
  NotificationListParams,
  NotificationPageResponse,
  UnreadCountResponse,
} from '@/types/notification'

export { notificationKeys }

function shouldRetryNotificationRequest(failureCount: number, error: unknown): boolean {
  if (axios.isAxiosError(error)) {
    const status = error.response?.status
    if (status === 400 || status === 401 || status === 403 || status === 404) {
      return false
    }
  }
  return failureCount < 1
}

export function useNotificationsQuery(params: NotificationListParams = {}) {
  const { isAuthenticated, user } = useAuth()
  const userId = user?.id ?? ''
  const normalizedParams = buildNotificationListQueryParams(params)

  return useQuery<NotificationPageResponse>({
    queryKey: notificationKeys.list(userId, normalizedParams),
    queryFn: () => notificationApi.list(normalizedParams),
    enabled: isAuthenticated && Boolean(user?.id),
    retry: shouldRetryNotificationRequest,
  })
}

export function useUnreadNotificationCountQuery() {
  const { isAuthenticated, user } = useAuth()
  const userId = user?.id ?? ''

  return useQuery<UnreadCountResponse>({
    queryKey: notificationKeys.unreadCount(userId),
    queryFn: () => notificationApi.getUnreadCount(),
    enabled: isAuthenticated && Boolean(user?.id),
    retry: shouldRetryNotificationRequest,
  })
}

export function useMarkNotificationReadMutation() {
  const queryClient = useQueryClient()
  const { user } = useAuth()

  return useMutation({
    mutationFn: (notificationId: string) => notificationApi.markAsRead(notificationId),
    onSuccess: async () => {
      await invalidateNotificationQueries(queryClient, user?.id)
    },
  })
}

export function useMarkAllNotificationsReadMutation() {
  const queryClient = useQueryClient()
  const { user } = useAuth()

  return useMutation({
    mutationFn: () => notificationApi.markAllAsRead(),
    onSuccess: async () => {
      await invalidateNotificationQueries(queryClient, user?.id)
    },
  })
}
