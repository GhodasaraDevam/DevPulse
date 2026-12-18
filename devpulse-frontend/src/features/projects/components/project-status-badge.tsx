import { Badge } from '@/components/ui'
import type { ProjectStatus } from '@/types/project'

const STATUS_BADGE_MAP: Record<
  ProjectStatus,
  { label: string; variant: 'default' | 'brand' | 'success' | 'warning' | 'outline' }
> = {
  PLANNED: { label: 'PLANNED', variant: 'outline' },
  ACTIVE: { label: 'ACTIVE', variant: 'brand' },
  ON_HOLD: { label: 'ON HOLD', variant: 'warning' },
  COMPLETED: { label: 'COMPLETED', variant: 'success' },
  ARCHIVED: { label: 'ARCHIVED', variant: 'default' },
}

export interface ProjectStatusBadgeProps {
  status: ProjectStatus
  className?: string
}

export function ProjectStatusBadge({ status, className }: ProjectStatusBadgeProps) {
  const config = STATUS_BADGE_MAP[status]
  return (
    <Badge variant={config.variant} className={className}>
      {config.label}
    </Badge>
  )
}
