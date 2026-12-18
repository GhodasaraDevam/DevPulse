import { createContext } from 'react'
import type {
  RealtimeConnectionState,
  RealtimeErrorKind,
  StompMessageHandler,
} from '@/api/websocket-manager'

export interface RealtimeContextValue {
  connectionState: RealtimeConnectionState
  isConnected: boolean
  error: string | null
  errorKind: RealtimeErrorKind
  subscribe: (destination: string, handler: StompMessageHandler) => () => void
}

export const RealtimeContext = createContext<RealtimeContextValue | null>(null)
