import { Badge } from '@/components/ui'
import { getDefectStatusLabel } from '../lib/defect-transitions'
import type { DefectPriority, DefectSeverity, DefectStatus } from '@/types/defect'

export function DefectStatusBadge({ status }: { status: DefectStatus }) {
  const variant = (() => {
    switch (status) {
      case 'NEW':
      case 'REOPENED':
        return 'danger'
      case 'PENDING_QA_REVIEW':
      case 'IN_PROGRESS':
        return 'warning'
      case 'RESOLVED':
        return 'brand'
      case 'VERIFIED':
      case 'CLOSED':
        return 'success'
      default:
        return 'outline'
    }
  })()
  return <Badge variant={variant}>{getDefectStatusLabel(status)}</Badge>
}

export function DefectSeverityBadge({ severity }: { severity: DefectSeverity }) {
  const variant = (() => {
    switch (severity) {
      case 'BLOCKER':
      case 'CRITICAL':
        return 'danger'
      case 'MAJOR':
        return 'warning'
      case 'MINOR':
        return 'default'
      default:
        return 'outline'
    }
  })()
  return <Badge variant={variant}>{severity}</Badge>
}

export function DefectPriorityBadge({ priority }: { priority: DefectPriority }) {
  const variant = (() => {
    switch (priority) {
      case 'CRITICAL':
        return 'danger'
      case 'HIGH':
        return 'warning'
      case 'MEDIUM':
        return 'brand'
      default:
        return 'outline'
    }
  })()
  return <Badge variant={variant}>{priority}</Badge>
}
