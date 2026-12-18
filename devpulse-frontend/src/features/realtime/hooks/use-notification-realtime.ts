import { useQueryClient } from '@tanstack/react-query'
import { useEffect, useRef, useState } from 'react'
import { useAuth } from '@/features/auth/hooks/use-auth'
import { invalidateNotificationQueries } from '@/features/notifications/lib/notification-query-keys'
import { useRealtime } from '@/features/realtime/hooks/use-realtime'
import { EventDeduplicator } from '@/features/realtime/lib/event-deduplicator'
import {
  processRealtimeNotificationMessage,
  USER_NOTIFICATIONS_DESTINATION,
} from '@/features/realtime/lib/notification-realtime-handler'

export function useNotificationRealtimeSync(): void {
  const { isAuthenticated, user } = useAuth()
  const { isConnected, subscribe } = useRealtime()
  const queryClient = useQueryClient()
  const [deduplicator] = useState(() => new EventDeduplicator())
  const activeSessionRef = useRef<{ userId: string | null; isAuthenticated: boolean }>({
    userId: user?.id ?? null,
    isAuthenticated,
  })
  const hasConnectedOnceRef = useRef(false)

  useEffect(() => {
    activeSessionRef.current = {
      userId: user?.id ?? null,
      isAuthenticated,
    }
    return () => {
      deduplicator.clear()
    }
  }, [deduplicator, isAuthenticated, user?.id])

  useEffect(() => {
    if (!isAuthenticated || !isConnected || !user?.id) {
      return
    }

    const subscribedUserId = user.id

    // Refresh authoritative REST state on reconnect so missed notifications are fetched.
    if (hasConnectedOnceRef.current) {
      void invalidateNotificationQueries(queryClient, subscribedUserId)
    }
    hasConnectedOnceRef.current = true

    return subscribe(USER_NOTIFICATIONS_DESTINATION, (message) => {
      void processRealtimeNotificationMessage(
        message.body,
        subscribedUserId,
        () =>
          activeSessionRef.current.isAuthenticated &&
          activeSessionRef.current.userId === subscribedUserId,
        deduplicator,
        queryClient,
      )
    })
  }, [isAuthenticated, isConnected, user?.id, subscribe, deduplicator, queryClient])
}
