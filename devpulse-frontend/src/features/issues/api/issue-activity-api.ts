import { apiClient } from '@/api/client'
import type { IssueActivityListParams, IssueActivityPageResponse } from '@/types/issue'

const DEFAULT_PAGE = 0
const DEFAULT_SIZE = 20
const MAX_SIZE = 100

export function buildIssueActivityListQueryParams(
  params: IssueActivityListParams = {},
): Record<string, string | number> {
  const safePage = Math.max(params.page ?? DEFAULT_PAGE, 0)
  const safeSize = Math.min(Math.max(params.size ?? DEFAULT_SIZE, 1), MAX_SIZE)

  const query: Record<string, string | number> = {
    page: safePage,
    size: safeSize,
  }

  if (params.activityType) {
    query.activityType = params.activityType
  }
  if (params.actorId?.trim()) {
    query.actorId = params.actorId.trim()
  }

  return query
}

export const issueActivityApi = {
  async listActivities(
    workspaceId: string,
    projectId: string,
    issueId: string,
    params: IssueActivityListParams = {},
  ): Promise<IssueActivityPageResponse> {
    const response = await apiClient.get<IssueActivityPageResponse>(
      `/api/v1/workspaces/${workspaceId}/projects/${projectId}/issues/${issueId}/activities`,
      {
        params: buildIssueActivityListQueryParams(params),
      },
    )
    return response.data
  },
}
