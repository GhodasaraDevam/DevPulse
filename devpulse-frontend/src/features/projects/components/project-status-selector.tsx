import { Check, ChevronDown } from 'lucide-react'
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuLabel,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
  Spinner,
} from '@/components/ui'
import { ProjectStatusBadge } from '@/features/projects/components/project-status-badge'
import { useUpdateProjectStatusMutation } from '@/features/projects/hooks/use-projects'
import { normalizeApiError } from '@/lib/api-error'
import type { ProjectStatus } from '@/types/project'

const PROJECT_STATUS_OPTIONS: Array<{ value: ProjectStatus; label: string }> = [
  { value: 'PLANNED', label: 'Planned' },
  { value: 'ACTIVE', label: 'Active' },
  { value: 'ON_HOLD', label: 'On hold' },
  { value: 'COMPLETED', label: 'Completed' },
  { value: 'ARCHIVED', label: 'Archived' },
]

export interface ProjectStatusSelectorProps {
  workspaceId: string
  projectId: string
  currentStatus: ProjectStatus
  onError?: (message: string | null) => void
}

export function ProjectStatusSelector({
  workspaceId,
  projectId,
  currentStatus,
  onError,
}: ProjectStatusSelectorProps) {
  const updateStatus = useUpdateProjectStatusMutation(workspaceId, projectId)

  const handleSelectStatus = async (nextStatus: ProjectStatus) => {
    if (updateStatus.isPending || nextStatus === currentStatus) return
    onError?.(null)
    try {
      await updateStatus.mutateAsync({ status: nextStatus })
    } catch (error) {
      const normalized = normalizeApiError(error)
      onError?.(normalized.message)
    }
  }

  return (
    <DropdownMenu>
      <DropdownMenuTrigger
        aria-label="Change project status"
        disabled={updateStatus.isPending}
        className="inline-flex h-8 items-center gap-2 rounded-md border border-slate-200 bg-white px-2.5 text-xs font-medium text-slate-700 shadow-xs transition-colors hover:bg-slate-50 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-indigo-500 disabled:pointer-events-none disabled:opacity-60 cursor-pointer"
      >
        <ProjectStatusBadge status={currentStatus} />
        {updateStatus.isPending ? (
          <Spinner size="sm" className="text-slate-400" />
        ) : (
          <ChevronDown className="h-3.5 w-3.5 text-slate-400" aria-hidden="true" />
        )}
      </DropdownMenuTrigger>
      <DropdownMenuContent align="right" className="w-48">
        <DropdownMenuLabel>Change status</DropdownMenuLabel>
        <DropdownMenuSeparator />
        {PROJECT_STATUS_OPTIONS.map((option) => {
          const isCurrent = option.value === currentStatus
          return (
            <DropdownMenuItem
              key={option.value}
              disabled={updateStatus.isPending || isCurrent}
              onClick={() => void handleSelectStatus(option.value)}
              className="justify-between text-xs"
            >
              <span>{option.label}</span>
              {isCurrent && <Check className="h-3.5 w-3.5 text-indigo-600" aria-hidden="true" />}
            </DropdownMenuItem>
          )
        })}
      </DropdownMenuContent>
    </DropdownMenu>
  )
}
