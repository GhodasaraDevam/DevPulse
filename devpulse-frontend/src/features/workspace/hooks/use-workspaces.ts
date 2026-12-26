import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import axios from 'axios'
import { workspaceApi } from '@/features/workspace/api/workspace-api'
import { workspaceKeys } from '@/features/workspace/lib/workspace-query-keys'
import type {
  AddWorkspaceMemberRequest,
  CreateWorkspaceRequest,
  UpdateWorkspaceMemberQaRoleRequest,
  UpdateWorkspaceMemberRoleRequest,
  UpdateWorkspaceRequest,
  WorkspaceMemberResponse,
  WorkspaceResponse,
} from '@/types/workspace'

export { workspaceKeys }

function shouldRetryWorkspaceRequest(failureCount: number, error: unknown): boolean {
  if (axios.isAxiosError(error)) {
    const status = error.response?.status
    if (status === 400 || status === 401 || status === 403 || status === 404) {
      return false
    }
  }
  return failureCount < 1
}

export function useWorkspacesQuery() {
  return useQuery<WorkspaceResponse[]>({
    queryKey: workspaceKeys.all,
    queryFn: () => workspaceApi.list(),
  })
}

export function useWorkspaceQuery(workspaceId: string | undefined) {
  return useQuery<WorkspaceResponse>({
    queryKey: workspaceKeys.detail(workspaceId ?? ''),
    queryFn: () => workspaceApi.getById(workspaceId!),
    enabled: Boolean(workspaceId),
    retry: shouldRetryWorkspaceRequest,
  })
}

export function useWorkspaceMembersQuery(workspaceId: string | undefined, enabled = true) {
  return useQuery<WorkspaceMemberResponse[]>({
    queryKey: workspaceKeys.members(workspaceId ?? ''),
    queryFn: () => workspaceApi.listMembers(workspaceId!),
    enabled: Boolean(workspaceId) && enabled,
    retry: shouldRetryWorkspaceRequest,
  })
}

export function useCreateWorkspaceMutation() {
  const queryClient = useQueryClient()

  return useMutation({
    mutationFn: (payload: CreateWorkspaceRequest) => workspaceApi.create(payload),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: workspaceKeys.all })
    },
  })
}

export function useUpdateWorkspaceMutation(workspaceId: string) {
  const queryClient = useQueryClient()

  return useMutation({
    mutationFn: (payload: UpdateWorkspaceRequest) => workspaceApi.update(workspaceId, payload),
    onSuccess: async (updatedWorkspace) => {
      queryClient.setQueryData(workspaceKeys.detail(workspaceId), updatedWorkspace)
      await queryClient.invalidateQueries({ queryKey: workspaceKeys.all })
    },
  })
}

export function useDeleteWorkspaceMutation(workspaceId: string) {
  const queryClient = useQueryClient()

  return useMutation({
    mutationFn: () => workspaceApi.remove(workspaceId),
    onSuccess: async () => {
      queryClient.removeQueries({ queryKey: workspaceKeys.detail(workspaceId) })
      queryClient.removeQueries({ queryKey: workspaceKeys.members(workspaceId) })
      await queryClient.invalidateQueries({ queryKey: workspaceKeys.all })
    },
  })
}

export function useAddWorkspaceMemberMutation(workspaceId: string) {
  const queryClient = useQueryClient()

  return useMutation({
    mutationFn: (payload: AddWorkspaceMemberRequest) =>
      workspaceApi.addMember(workspaceId, payload),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: workspaceKeys.members(workspaceId) })
    },
  })
}

export function useUpdateWorkspaceMemberRoleMutation(workspaceId: string) {
  const queryClient = useQueryClient()

  return useMutation({
    mutationFn: ({
      userId,
      payload,
    }: {
      userId: string
      payload: UpdateWorkspaceMemberRoleRequest
    }) => workspaceApi.updateMemberRole(workspaceId, userId, payload),
    onSuccess: async () => {
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: workspaceKeys.members(workspaceId) }),
        queryClient.invalidateQueries({ queryKey: workspaceKeys.detail(workspaceId) }),
        queryClient.invalidateQueries({ queryKey: workspaceKeys.all }),
      ])
    },
  })
}

export function useUpdateWorkspaceMemberQaRoleMutation(workspaceId: string) {
  const queryClient = useQueryClient()

  return useMutation({
    mutationFn: ({
      userId,
      payload,
    }: {
      userId: string
      payload: UpdateWorkspaceMemberQaRoleRequest
    }) => workspaceApi.updateMemberQaRole(workspaceId, userId, payload),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: workspaceKeys.members(workspaceId) })
    },
  })
}

export function useRemoveWorkspaceMemberMutation(workspaceId: string) {
  const queryClient = useQueryClient()

  return useMutation({
    mutationFn: (userId: string) => workspaceApi.removeMember(workspaceId, userId),
    onSuccess: async () => {
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: workspaceKeys.members(workspaceId) }),
        queryClient.invalidateQueries({ queryKey: workspaceKeys.detail(workspaceId) }),
        queryClient.invalidateQueries({ queryKey: workspaceKeys.all }),
      ])
    },
  })
}
