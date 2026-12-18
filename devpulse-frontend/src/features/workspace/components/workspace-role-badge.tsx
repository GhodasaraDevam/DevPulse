import { Badge } from '@/components/ui'
import type { WorkspaceRole } from '@/types/workspace'

function getRoleBadgeVariant(role: WorkspaceRole) {
  switch (role) {
    case 'ADMIN':
      return 'brand' as const
    case 'MAINTAINER':
      return 'default' as const
    case 'MEMBER':
      return 'outline' as const
  }
}

export interface WorkspaceRoleBadgeProps {
  role: WorkspaceRole
  className?: string
}

export function WorkspaceRoleBadge({ role, className }: WorkspaceRoleBadgeProps) {
  return (
    <Badge variant={getRoleBadgeVariant(role)} className={className}>
      {role}
    </Badge>
  )
}
