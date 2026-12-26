import type { DefectResponse, DefectStatus } from '@/types/defect'
import type { EffectiveQaRole } from '@/types/workspace'

export interface PermittedTransitionOption {
  target: DefectStatus
  label: string
  requiresReason?: boolean
  requiresResolutionNotes?: boolean
  requiresFixedInBuild?: boolean
  requiresProposedResolution?: boolean
  requiresDuplicateTarget?: boolean
  requiresAssignee?: boolean
}

export const DEFECT_STATUS_LABELS: Record<DefectStatus, string> = {
  NEW: 'New',
  TRIAGED: 'Triaged',
  IN_PROGRESS: 'In Progress',
  PENDING_QA_REVIEW: 'Pending QA Review',
  RESOLVED: 'Resolved',
  VERIFIED: 'Verified',
  CLOSED: 'Closed',
  REOPENED: 'Reopened',
  NOT_A_BUG: 'Not a Bug',
  DUPLICATE: 'Duplicate',
  DEFERRED: 'Deferred',
  CANNOT_REPRODUCE: 'Cannot Reproduce',
}

export function getDefectStatusLabel(status: DefectStatus): string {
  return DEFECT_STATUS_LABELS[status] ?? status
}

export function canSeeInternalQaComments(role: EffectiveQaRole): boolean {
  return role === 'ADMIN' || role === 'QA_LEAD' || role === 'QA'
}

export function canCreateDefect(role: EffectiveQaRole): boolean {
  return role !== 'NONE'
}

/**
 * Mirrors backend `DefectTransitionPolicy` exactly.
 * Direct `RESOLVED -> CLOSED` is permanently forbidden.
 * Self-verification / self-confirmation is strictly blocked even for `ADMIN`.
 */
export function getPermittedTransitions(
  defect: DefectResponse,
  effectiveRole: EffectiveQaRole,
  currentUserId: string | undefined,
): { options: PermittedTransitionOption[]; blockedReasons: string[] } {
  const options: PermittedTransitionOption[] = []
  const blockedReasons: string[] = []
  if (defect.archived || effectiveRole === 'NONE') {
    if (defect.archived) blockedReasons.push('Archived defects cannot be transitioned until restored by an Admin.')
    if (effectiveRole === 'NONE') blockedReasons.push('Your QA role is NONE (read-only access).')
    return { options, blockedReasons }
  }

  const isAdmin = effectiveRole === 'ADMIN'
  const isQaLead = isAdmin || effectiveRole === 'QA_LEAD'
  const isQa = isQaLead || effectiveRole === 'QA'
  const isPm = isAdmin || effectiveRole === 'PROJECT_MANAGER'
  const isAssignee = Boolean(currentUserId && defect.assigneeId === currentUserId)
  const isAssignedDevOrAdmin = isAdmin || (effectiveRole === 'DEVELOPER' && isAssignee)

  switch (defect.status) {
    case 'NEW':
      if (isQaLead || isPm) {
        options.push({ target: 'TRIAGED', label: 'Triage & Assign', requiresAssignee: true })
        options.push({ target: 'DEFERRED', label: 'Defer', requiresResolutionNotes: true })
      }
      if (isQa) {
        options.push({ target: 'NOT_A_BUG', label: 'Mark Not a Bug', requiresResolutionNotes: true })
        options.push({ target: 'CANNOT_REPRODUCE', label: 'Mark Cannot Reproduce', requiresResolutionNotes: true })
        options.push({ target: 'DUPLICATE', label: 'Mark Duplicate', requiresDuplicateTarget: true, requiresResolutionNotes: true })
      }
      break
    case 'TRIAGED':
      if (isAssignedDevOrAdmin) {
        options.push({ target: 'IN_PROGRESS', label: 'Start Work' })
        options.push({ target: 'PENDING_QA_REVIEW', label: 'Request QA Review', requiresProposedResolution: true, requiresResolutionNotes: true })
      }
      if (isQa) {
        options.push({ target: 'NOT_A_BUG', label: 'Mark Not a Bug', requiresResolutionNotes: true })
        options.push({ target: 'CANNOT_REPRODUCE', label: 'Mark Cannot Reproduce', requiresResolutionNotes: true })
        options.push({ target: 'DUPLICATE', label: 'Mark Duplicate', requiresDuplicateTarget: true, requiresResolutionNotes: true })
      }
      if (isQaLead || isPm) {
        options.push({ target: 'DEFERRED', label: 'Defer', requiresResolutionNotes: true })
      }
      break
    case 'IN_PROGRESS':
      if (isAssignedDevOrAdmin) {
        options.push({ target: 'RESOLVED', label: 'Mark Resolved', requiresFixedInBuild: true, requiresResolutionNotes: true })
        options.push({ target: 'PENDING_QA_REVIEW', label: 'Request QA Review', requiresProposedResolution: true, requiresResolutionNotes: true })
        options.push({ target: 'TRIAGED', label: 'Return to Triage', requiresReason: true })
      } else if (isQaLead) {
        options.push({ target: 'TRIAGED', label: 'Return to Triage', requiresReason: true })
      }
      if (isQaLead || isPm) {
        options.push({ target: 'DEFERRED', label: 'Defer', requiresResolutionNotes: true })
      }
      break
    case 'PENDING_QA_REVIEW':
      if (isQa) {
        if (currentUserId && defect.proposedResolutionById === currentUserId) {
          blockedReasons.push('Separation of duties: you proposed this disposition and cannot confirm it.')
        } else {
          options.push({ target: 'NOT_A_BUG', label: 'Confirm Not a Bug' })
          options.push({ target: 'CANNOT_REPRODUCE', label: 'Confirm Cannot Reproduce' })
        }
        options.push({ target: 'REOPENED', label: 'Reject & Reopen', requiresReason: true })
      }
      if (isQaLead) {
        options.push({ target: 'TRIAGED', label: 'Return to Triage', requiresReason: true })
      }
      break
    case 'RESOLVED':
      blockedReasons.push('Direct RESOLVED → CLOSED is forbidden; QA must verify the fix first.')
      if (isQa) {
        if (currentUserId && defect.lastResolvedById === currentUserId) {
          blockedReasons.push('Separation of duties: the resolver cannot verify their own fix (including workspace ADMIN).')
        } else {
          options.push({ target: 'VERIFIED', label: 'Verify Fix' })
        }
        options.push({ target: 'REOPENED', label: 'Reopen Defect', requiresReason: true })
      }
      break
    case 'VERIFIED':
      if (isQa) {
        options.push({ target: 'CLOSED', label: 'Close Defect' })
        options.push({ target: 'REOPENED', label: 'Reopen Defect', requiresReason: true })
      }
      break
    case 'REOPENED':
      if (isQaLead || isPm) {
        options.push({ target: 'TRIAGED', label: 'Triage' })
        options.push({ target: 'DEFERRED', label: 'Defer', requiresResolutionNotes: true })
      }
      if (isAssignedDevOrAdmin) {
        options.push({ target: 'IN_PROGRESS', label: 'Resume Work' })
      }
      if (isQa) {
        options.push({ target: 'DUPLICATE', label: 'Mark Duplicate', requiresDuplicateTarget: true, requiresResolutionNotes: true })
      }
      break
    case 'CLOSED':
    case 'DUPLICATE':
      if (isQaLead) {
        options.push({ target: 'REOPENED', label: 'Reopen Defect', requiresReason: true })
      } else {
        blockedReasons.push('Only QA_LEAD or workspace ADMIN can reopen CLOSED or DUPLICATE defects.')
      }
      break
    case 'NOT_A_BUG':
    case 'CANNOT_REPRODUCE':
      if (isQa) {
        options.push({ target: 'REOPENED', label: 'Reopen Defect', requiresReason: true })
      }
      break
    case 'DEFERRED':
      if (isQaLead || isPm) {
        options.push({ target: 'TRIAGED', label: 'Reactivate to Triage', requiresReason: true })
        options.push({ target: 'REOPENED', label: 'Reopen Defect', requiresReason: true })
      }
      break
  }

  return { options, blockedReasons }
}
