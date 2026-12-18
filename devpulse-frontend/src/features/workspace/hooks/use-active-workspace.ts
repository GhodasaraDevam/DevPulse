import { useContext } from 'react'
import {
  ActiveWorkspaceContext,
  type ActiveWorkspaceContextValue,
} from '@/features/workspace/context/active-workspace-context-value'

export function useActiveWorkspace(): ActiveWorkspaceContextValue {
  const context = useContext(ActiveWorkspaceContext)
  if (!context) {
    throw new Error('useActiveWorkspace must be used within an ActiveWorkspaceProvider')
  }
  return context
}
