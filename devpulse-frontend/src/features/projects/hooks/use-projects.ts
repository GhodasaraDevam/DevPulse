import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import axios from 'axios'
import { projectApi } from '@/features/projects/api/project-api'
import { projectKeys } from '@/features/projects/lib/project-query-keys'
import type {
  CreateProjectRequest,
  ProjectListParams,
  ProjectPageResponse,
  ProjectResponse,
  UpdateProjectRequest,
  UpdateProjectStatusRequest,
} from '@/types/project'

export { projectKeys }

function shouldRetryProjectRequest(failureCount: number, error: unknown): boolean {
  if (axios.isAxiosError(error)) {
    const status = error.response?.status
    if (status === 400 || status === 401 || status === 403 || status === 404) {
      return false
    }
  }
  return failureCount < 1
}

export function useProjectsQuery(
  workspaceId: string | null | undefined,
  params: ProjectListParams = {},
) {
  const normalizedParams: Required<ProjectListParams> = {
    page: params.page ?? 0,
    size: params.size ?? 20,
    sort: params.sort ?? 'createdAt,DESC',
  }

  return useQuery<ProjectPageResponse>({
    queryKey: projectKeys.list(workspaceId ?? '', normalizedParams),
    queryFn: () => projectApi.list(workspaceId!, normalizedParams),
    enabled: Boolean(workspaceId),
    retry: shouldRetryProjectRequest,
  })
}

export function useProjectQuery(
  workspaceId: string | null | undefined,
  projectId: string | null | undefined,
) {
  return useQuery<ProjectResponse>({
    queryKey: projectKeys.detail(workspaceId ?? '', projectId ?? ''),
    queryFn: () => projectApi.getById(workspaceId!, projectId!),
    enabled: Boolean(workspaceId) && Boolean(projectId),
    retry: shouldRetryProjectRequest,
  })
}

export function useCreateProjectMutation(workspaceId: string) {
  const queryClient = useQueryClient()

  return useMutation({
    mutationFn: (payload: CreateProjectRequest) => projectApi.create(workspaceId, payload),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: projectKeys.all(workspaceId) })
    },
  })
}

export function useUpdateProjectMutation(workspaceId: string, projectId: string) {
  const queryClient = useQueryClient()

  return useMutation({
    mutationFn: (payload: UpdateProjectRequest) =>
      projectApi.update(workspaceId, projectId, payload),
    onSuccess: async (updatedProject) => {
      queryClient.setQueryData(projectKeys.detail(workspaceId, projectId), updatedProject)
      await queryClient.invalidateQueries({ queryKey: projectKeys.all(workspaceId) })
    },
  })
}

export function useUpdateProjectStatusMutation(workspaceId: string, projectId: string) {
  const queryClient = useQueryClient()

  return useMutation({
    mutationFn: (payload: UpdateProjectStatusRequest) =>
      projectApi.updateStatus(workspaceId, projectId, payload),
    onSuccess: async (updatedProject) => {
      queryClient.setQueryData(projectKeys.detail(workspaceId, projectId), updatedProject)
      await queryClient.invalidateQueries({ queryKey: projectKeys.all(workspaceId) })
    },
  })
}

export function useDeleteProjectMutation(workspaceId: string, projectId: string) {
  const queryClient = useQueryClient()

  return useMutation({
    mutationFn: () => projectApi.delete(workspaceId, projectId),
    onSuccess: async () => {
      queryClient.removeQueries({
        queryKey: projectKeys.detail(workspaceId, projectId),
        exact: true,
      })
      await queryClient.invalidateQueries({ queryKey: projectKeys.all(workspaceId) })
    },
  })
}
