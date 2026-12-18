import { useContext } from 'react'
import {
  RealtimeContext,
  type RealtimeContextValue,
} from '@/features/realtime/context/realtime-context-value'

export function useRealtime(): RealtimeContextValue {
  const context = useContext(RealtimeContext)
  if (!context) {
    throw new Error('useRealtime must be used within a RealtimeProvider')
  }
  return context
}
