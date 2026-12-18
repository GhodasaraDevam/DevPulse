import { createContext } from 'react'
import type { NormalizedApiError } from '@/types/auth'
import type { WorkspaceResponse } from '@/types/workspace'

export interface ActiveWorkspaceContextValue {
  workspaceId: string | null
  workspace: WorkspaceResponse | null
  isLoading: boolean
  isFetching: boolean
  isError: boolean
  error: NormalizedApiError | null
  refetch: () => void
}

export const ActiveWorkspaceContext = createContext<ActiveWorkspaceContextValue | null>(null)
