import type { WorkspaceMemberResponse } from '../../../types/workspace.ts'

export function buildWorkspaceMemberMap(
  members: ReadonlyArray<WorkspaceMemberResponse> | undefined,
): Map<string, WorkspaceMemberResponse> {
  const map = new Map<string, WorkspaceMemberResponse>()
  if (!members) {
    return map
  }
  for (const member of members) {
    map.set(member.userId, member)
  }
  return map
}

export function resolveAssigneeDisplayName(
  memberMap: ReadonlyMap<string, WorkspaceMemberResponse>,
  assigneeId: string | null | undefined,
): string {
  if (!assigneeId) {
    return 'Unassigned'
  }
  const member = memberMap.get(assigneeId)
  if (!member) {
    return assigneeId
  }
  return member.fullName || member.email || assigneeId
}
