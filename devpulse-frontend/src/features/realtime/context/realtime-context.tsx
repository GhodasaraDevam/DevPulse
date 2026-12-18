import {
  useCallback,
  useEffect,
  useMemo,
  useState,
  type ReactNode,
} from 'react'
import {
  WebSocketManager,
  type RealtimeStatusSnapshot,
  type StompMessageHandler,
} from '@/api/websocket-manager'
import { useAuth } from '@/features/auth/hooks/use-auth'
import { useNotificationRealtimeSync } from '@/features/realtime/hooks/use-notification-realtime'
import {
  RealtimeContext,
  type RealtimeContextValue,
} from '@/features/realtime/context/realtime-context-value'

export interface RealtimeProviderProps {
  children: ReactNode
}

function NotificationRealtimeBridge() {
  useNotificationRealtimeSync()
  return null
}

export function RealtimeProvider({ children }: RealtimeProviderProps) {
  const { status: authStatus, accessToken } = useAuth()
  const [manager] = useState(() => new WebSocketManager())

  const [snapshot, setSnapshot] = useState<RealtimeStatusSnapshot>(() =>
    manager.getStatus(),
  )

  useEffect(() => {
    const unsubscribeStatus = manager.onStatusChange(setSnapshot)
    return () => {
      unsubscribeStatus()
      void manager.deactivate()
    }
  }, [manager])

  useEffect(() => {
    if (authStatus === 'authenticated' && accessToken) {
      manager.connect()
    } else if (authStatus === 'unauthenticated') {
      void manager.deactivate()
    }
  }, [manager, authStatus, accessToken])

  const subscribe = useCallback(
    (destination: string, handler: StompMessageHandler) => {
      return manager.subscribe(destination, handler)
    },
    [manager],
  )

  const value = useMemo<RealtimeContextValue>(
    () => ({
      connectionState: snapshot.state,
      isConnected: snapshot.state === 'connected',
      error: snapshot.error,
      errorKind: snapshot.errorKind,
      subscribe,
    }),
    [snapshot, subscribe],
  )

  return (
    <RealtimeContext.Provider value={value}>
      <NotificationRealtimeBridge />
      {children}
    </RealtimeContext.Provider>
  )
}
