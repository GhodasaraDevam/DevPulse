import { format } from 'date-fns'
import type { WorkspaceMemberResponse } from '@/types/workspace'

export interface ResolvedMemberSummary {
  name: string
  email: string | null
}

const ISO_DATE_ONLY_REGEX = /^(\d{4})-(\d{2})-(\d{2})$/
const HEX_COLOR_REGEX = /^#[0-9A-Fa-f]{6}$/

export function buildMemberSummaryMap(
  members: readonly WorkspaceMemberResponse[] | undefined,
): ReadonlyMap<string, WorkspaceMemberResponse> {
  const map = new Map<string, WorkspaceMemberResponse>()
  if (!members) return map
  for (const member of members) {
    map.set(member.userId, member)
  }
  return map
}

export function resolveMemberSummary(
  membersMap: ReadonlyMap<string, WorkspaceMemberResponse>,
  userId: string | null | undefined,
  emptyFallback: string,
): ResolvedMemberSummary {
  if (!userId) {
    return { name: emptyFallback, email: null }
  }
  const member = membersMap.get(userId)
  if (!member) {
    return { name: 'Unknown member', email: null }
  }
  return { name: member.fullName, email: member.email }
}

/**
 * Formats a date-only YYYY-MM-DD string using local calendar parts so UTC parsing
 * never shifts the date backward/forward across timezones.
 */
export function formatIssueDueDate(dueDate: string | null | undefined): string {
  if (!dueDate) return 'No due date'
  const match = ISO_DATE_ONLY_REGEX.exec(dueDate.trim())
  if (!match) return '—'
  const year = Number(match[1])
  const month = Number(match[2])
  const day = Number(match[3])
  const localDate = new Date(year, month - 1, day)
  if (
    Number.isNaN(localDate.getTime()) ||
    localDate.getFullYear() !== year ||
    localDate.getMonth() !== month - 1 ||
    localDate.getDate() !== day
  ) {
    return '—'
  }
  return format(localDate, 'MMM d, yyyy')
}

export function formatIssueTimestamp(iso: string | null | undefined): string {
  if (!iso) return '—'
  const parsed = new Date(iso)
  if (Number.isNaN(parsed.getTime())) return '—'
  return format(parsed, 'MMM d, yyyy · h:mm a')
}

export function getSafeLabelColor(color: string | null | undefined): string | null {
  if (!color) return null
  const trimmed = color.trim()
  return HEX_COLOR_REGEX.test(trimmed) ? trimmed : null
}
