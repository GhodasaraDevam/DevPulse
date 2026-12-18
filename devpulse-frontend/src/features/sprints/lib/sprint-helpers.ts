import type { NormalizedApiError } from '@/types/auth'
import type { SprintStatus } from '@/types/sprint'

export type EditableSprintField = 'name' | 'goal' | 'startDate' | 'endDate'

export interface SprintAvailableActions {
  canStart: boolean
  canComplete: boolean
  canDelete: boolean
  canEditDetails: boolean
  canEditDates: boolean
  canReopen: false
  startBlockedReason?: string
}

const SPRINT_STATUS_LABELS: Record<SprintStatus, string> = {
  PLANNED: 'Planned',
  ACTIVE: 'Active',
  COMPLETED: 'Completed',
}

export function getSprintStatusLabel(status: SprintStatus): string {
  return SPRINT_STATUS_LABELS[status]
}

export function getEditableSprintFields(status: SprintStatus): readonly EditableSprintField[] {
  if (status === 'COMPLETED') {
    return ['name', 'goal']
  }
  return ['name', 'goal', 'startDate', 'endDate']
}

export function getAvailableSprintActions(
  status: SprintStatus,
  options: { hasOtherActiveSprint?: boolean } = {},
): SprintAvailableActions {
  const hasOtherActive = Boolean(options.hasOtherActiveSprint)

  switch (status) {
    case 'PLANNED':
      return {
        canStart: !hasOtherActive,
        canComplete: false,
        canDelete: true,
        canEditDetails: true,
        canEditDates: true,
        canReopen: false,
        ...(hasOtherActive
          ? { startBlockedReason: 'Another sprint is already active in this project.' }
          : {}),
      }
    case 'ACTIVE':
      return {
        canStart: false,
        canComplete: true,
        canDelete: false,
        canEditDetails: true,
        canEditDates: true,
        canReopen: false,
      }
    case 'COMPLETED':
      return {
        canStart: false,
        canComplete: false,
        canDelete: false,
        canEditDetails: true,
        canEditDates: false,
        canReopen: false,
      }
  }
}

export function isActiveSprintConflictError(error: NormalizedApiError): boolean {
  return error.status === 409 && error.message.toLowerCase().includes('active')
}

export function formatSprintErrorMessage(error: NormalizedApiError): string {
  if (isActiveSprintConflictError(error)) {
    return 'Only one sprint can be active per project. Complete the active sprint before starting another.'
  }
  return error.message
}
