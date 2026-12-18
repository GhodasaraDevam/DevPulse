import { Badge } from '@/components/ui'
import { getSprintStatusLabel } from '@/features/sprints/lib/sprint-helpers'
import type { SprintStatus } from '@/types/sprint'

const SPRINT_STATUS_VARIANTS: Record<SprintStatus, 'default' | 'success' | 'outline'> = {
  PLANNED: 'outline',
  ACTIVE: 'success',
  COMPLETED: 'default',
}

export interface SprintStatusBadgeProps {
  status: SprintStatus
}

export function SprintStatusBadge({ status }: SprintStatusBadgeProps) {
  return <Badge variant={SPRINT_STATUS_VARIANTS[status]}>{getSprintStatusLabel(status)}</Badge>
}
