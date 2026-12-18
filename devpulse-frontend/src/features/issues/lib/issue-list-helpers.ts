import type { IssueListParams } from '@/types/issue'
import type { WorkspaceMemberResponse } from '@/types/workspace'

export function buildMemberNameMap(
  members: readonly WorkspaceMemberResponse[] | undefined,
): ReadonlyMap<string, string> {
  const map = new Map<string, string>()
  if (!members) return map
  for (const member of members) {
    map.set(member.userId, member.fullName)
  }
  return map
}

export function resolveMemberDisplayName(
  memberNames: ReadonlyMap<string, string>,
  userId: string | null | undefined,
  emptyFallback: string,
): string {
  if (!userId) {
    return emptyFallback
  }
  return memberNames.get(userId) ?? 'Unknown member'
}

export function hasActiveIssueFilters(params: IssueListParams): boolean {
  return Boolean(
    params.status ||
      params.priority ||
      params.issueType ||
      params.assigneeId?.trim() ||
      params.search?.trim(),
  )
}
