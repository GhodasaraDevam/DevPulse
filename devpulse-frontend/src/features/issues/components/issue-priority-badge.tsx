import { Badge } from '@/components/ui'
import type { IssuePriority } from '@/types/issue'

const PRIORITY_BADGE_MAP: Record<
  IssuePriority,
  { label: string; variant: 'default' | 'warning' | 'danger' | 'outline' }
> = {
  LOW: { label: 'LOW', variant: 'outline' },
  MEDIUM: { label: 'MEDIUM', variant: 'default' },
  HIGH: { label: 'HIGH', variant: 'warning' },
  CRITICAL: { label: 'CRITICAL', variant: 'danger' },
}

export interface IssuePriorityBadgeProps {
  priority: IssuePriority
  className?: string
}

export function IssuePriorityBadge({ priority, className }: IssuePriorityBadgeProps) {
  const config = PRIORITY_BADGE_MAP[priority]
  return (
    <Badge variant={config.variant} className={className}>
      {config.label}
    </Badge>
  )
}
