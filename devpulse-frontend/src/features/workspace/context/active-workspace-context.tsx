import { useMemo, type ReactNode } from 'react'
import { useParams } from 'react-router-dom'
import {
  ActiveWorkspaceContext,
  type ActiveWorkspaceContextValue,
} from '@/features/workspace/context/active-workspace-context-value'
import { useWorkspaceQuery } from '@/features/workspace/hooks/use-workspaces'
import { normalizeApiError } from '@/lib/api-error'

export interface ActiveWorkspaceProviderProps {
  children: ReactNode
}

export function ActiveWorkspaceProvider({ children }: ActiveWorkspaceProviderProps) {
  const { workspaceId } = useParams<{ workspaceId: string }>()
  const { data, isLoading, isFetching, isError, error, refetch } = useWorkspaceQuery(workspaceId)

  const value = useMemo<ActiveWorkspaceContextValue>(
    () => ({
      workspaceId: workspaceId ?? null,
      workspace: workspaceId ? (data ?? null) : null,
      isLoading: Boolean(workspaceId) && isLoading,
      isFetching: Boolean(workspaceId) && isFetching,
      isError: Boolean(workspaceId) && isError,
      error: workspaceId && isError ? normalizeApiError(error) : null,
      refetch: () => {
        if (workspaceId) {
          void refetch()
        }
      },
    }),
    [workspaceId, data, isLoading, isFetching, isError, error, refetch],
  )

  return (
    <ActiveWorkspaceContext.Provider value={value}>{children}</ActiveWorkspaceContext.Provider>
  )
}
