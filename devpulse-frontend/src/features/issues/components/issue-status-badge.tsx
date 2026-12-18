import { Badge } from '@/components/ui'
import type { IssueStatus } from '@/types/issue'

const STATUS_BADGE_MAP: Record<
  IssueStatus,
  { label: string; variant: 'default' | 'brand' | 'success' | 'warning' | 'danger' | 'outline' }
> = {
  BACKLOG: { label: 'BACKLOG', variant: 'outline' },
  TODO: { label: 'TODO', variant: 'default' },
  IN_PROGRESS: { label: 'IN PROGRESS', variant: 'brand' },
  IN_REVIEW: { label: 'IN REVIEW', variant: 'warning' },
  DONE: { label: 'DONE', variant: 'success' },
  CANCELLED: { label: 'CANCELLED', variant: 'danger' },
}

export interface IssueStatusBadgeProps {
  status: IssueStatus
  className?: string
}

export function IssueStatusBadge({ status, className }: IssueStatusBadgeProps) {
  const config = STATUS_BADGE_MAP[status]
  return (
    <Badge variant={config.variant} className={className}>
      {config.label}
    </Badge>
  )
}
