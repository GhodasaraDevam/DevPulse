import { useQueryClient } from '@tanstack/react-query'
import { useEffect, useState } from 'react'
import { useAuth } from '@/features/auth/hooks/use-auth'
import { useRealtime } from '@/features/realtime/hooks/use-realtime'
import { EventDeduplicator } from '@/features/realtime/lib/event-deduplicator'
import { AnalyticsInvalidationScheduler } from '@/features/realtime/lib/analytics-invalidation-scheduler'
import {
  isValidUuid,
  parseWorkspaceEventMessage,
} from '@/features/realtime/lib/workspace-event-contract'
import {
  routeWorkspaceEvent,
  type AnalyticsScheduleTarget,
  type QueryInvalidator,
} from '@/features/realtime/lib/workspace-event-router'

export function processWorkspaceMessage(
  rawBody: string,
  expectedWorkspaceId: string,
  deduplicator: EventDeduplicator,
  invalidator: QueryInvalidator,
  analyticsScheduler?: AnalyticsScheduleTarget,
): Promise<void> {
  const envelope = parseWorkspaceEventMessage(rawBody, expectedWorkspaceId)
  if (!envelope) {
    return Promise.resolve()
  }
  if (!deduplicator.shouldProcess(envelope.eventId)) {
    return Promise.resolve()
  }
  return routeWorkspaceEvent(envelope, invalidator, analyticsScheduler)
}

export function useWorkspaceRealtimeSync(workspaceId: string | null | undefined): void {
  const { isAuthenticated, user } = useAuth()
  const { isConnected, subscribe } = useRealtime()
  const queryClient = useQueryClient()
  const [deduplicator] = useState(() => new EventDeduplicator())
  const [analyticsScheduler] = useState(() => new AnalyticsInvalidationScheduler(queryClient))

  useEffect(() => {
    return () => {
      deduplicator.clear()
      analyticsScheduler.cancelAll()
    }
  }, [deduplicator, analyticsScheduler, user?.id])

  useEffect(() => {
    if (!isAuthenticated || !isConnected || !isValidUuid(workspaceId)) {
      analyticsScheduler.cancelAll()
      return
    }

    const destination = `/topic/workspaces/${workspaceId}/events`
    const unsubscribe = subscribe(destination, (message) => {
      void processWorkspaceMessage(
        message.body,
        workspaceId,
        deduplicator,
        queryClient,
        analyticsScheduler,
      )
    })

    return () => {
      unsubscribe()
      analyticsScheduler.cancelAll()
    }
  }, [
    isAuthenticated,
    isConnected,
    workspaceId,
    subscribe,
    deduplicator,
    analyticsScheduler,
    queryClient,
  ])
}
