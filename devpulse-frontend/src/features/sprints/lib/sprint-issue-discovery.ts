import { sprintApi } from '@/features/sprints/api/sprint-api'

const DISCOVERY_PAGE_SIZE = 100

/**
 * Discovers all issue IDs currently assigned to any sprint (PLANNED, ACTIVE, or COMPLETED)
 * in a project by paging through all project sprints and their issue lists.
 * Sprints with `issueCount === 0` are skipped to avoid unnecessary requests.
 */
export async function fetchAllAssignedSprintIssueIds(
  workspaceId: string,
  projectId: string,
): Promise<Set<string>> {
  const assignedIds = new Set<string>()
  const sprintsWithIssues: string[] = []

  let sprintPage = 0
  while (true) {
    const response = await sprintApi.list(workspaceId, projectId, {
      page: sprintPage,
      size: DISCOVERY_PAGE_SIZE,
    })
    for (const sprint of response.content) {
      if (sprint.issueCount > 0) {
        sprintsWithIssues.push(sprint.id)
      }
    }
    if (response.last || response.content.length === 0) {
      break
    }
    sprintPage += 1
  }

  await Promise.all(
    sprintsWithIssues.map(async (sprintId) => {
      let issuePage = 0
      while (true) {
        const issueResponse = await sprintApi.listIssues(workspaceId, projectId, sprintId, {
          page: issuePage,
          size: DISCOVERY_PAGE_SIZE,
        })
        for (const issue of issueResponse.content) {
          assignedIds.add(issue.id)
        }
        if (issueResponse.last || issueResponse.content.length === 0) {
          break
        }
        issuePage += 1
      }
    }),
  )

  return assignedIds
}
