import {
  Activity,
  BarChart3,
  Bell,
  Bug,
  Building2,
  Check,
  ChevronsUpDown,
  CircleDot,
  FolderKanban,
  Layers,
  LayoutDashboard,
  Settings,
  ShieldCheck,
  X,
} from 'lucide-react'
import { useRef, type RefObject } from 'react'
import { NavLink, useNavigate } from 'react-router-dom'
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuLabel,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from '@/components/ui'
import { useModalFocusAndEscape } from '@/lib/modal-accessibility'
import { useActiveWorkspace } from '@/features/workspace/hooks/use-active-workspace'
import { useWorkspacesQuery } from '@/features/workspace/hooks/use-workspaces'
import { cn } from '@/lib/utils'

export interface SidebarProps {
  mobileOpen: boolean
  onCloseMobile: () => void
  returnFocusRef?: RefObject<HTMLElement | null>
}

function getWorkspaceInitials(name: string | undefined): string {
  if (!name) return 'WS'
  const trimmed = name.trim()
  return trimmed.slice(0, 2).toUpperCase() || 'WS'
}

export function Sidebar({ mobileOpen, onCloseMobile, returnFocusRef }: SidebarProps) {
  const mobileDrawerRef = useRef<HTMLElement>(null)
  const { workspaceId, workspace, isLoading: isWorkspaceLoading, isError: isWorkspaceError } =
    useActiveWorkspace()
  const { data: workspaces } = useWorkspacesQuery()
  const navigate = useNavigate()

  useModalFocusAndEscape({
    open: mobileOpen,
    containerRef: mobileDrawerRef,
    onClose: onCloseMobile,
    returnFocusRef,
  })

  const workspaceNavItems = workspaceId
    ? [
        {
          label: 'Overview',
          to: `/workspaces/${workspaceId}/overview`,
          icon: LayoutDashboard,
        },
        {
          label: 'Projects',
          to: `/workspaces/${workspaceId}/projects`,
          icon: FolderKanban,
        },
        {
          label: 'Issues',
          to: `/workspaces/${workspaceId}/issues`,
          icon: CircleDot,
        },
        {
          label: 'QA Defects',
          to: `/workspaces/${workspaceId}/defects`,
          icon: Bug,
        },
        {
          label: 'QA Dashboard',
          to: `/workspaces/${workspaceId}/qa-dashboard`,
          icon: ShieldCheck,
        },
        {
          label: 'Sprints',
          to: `/workspaces/${workspaceId}/sprints`,
          icon: Layers,
        },
        {
          label: 'Analytics',
          to: `/workspaces/${workspaceId}/analytics`,
          icon: BarChart3,
        },
        {
          label: 'Settings',
          to: `/workspaces/${workspaceId}/settings`,
          icon: Settings,
        },
      ]
    : [
        {
          label: 'Workspaces',
          to: '/workspaces',
          icon: Building2,
        },
      ]

  const accountNavItems = [
    {
      label: 'Notifications',
      to: '/notifications',
      icon: Bell,
    },
    {
      label: 'Settings',
      to: '/settings',
      icon: Settings,
    },
  ]

  const selectorLabel = !workspaceId
    ? 'Select workspace'
    : workspace
      ? workspace.name
      : isWorkspaceLoading
        ? 'Loading workspace...'
        : isWorkspaceError
          ? 'Unavailable workspace'
          : 'Select workspace'

  const sidebarContent = (
    <div className="flex h-full flex-col border-r border-slate-200/80 bg-white">
      {/* Brand header */}
      <div className="flex h-14 items-center justify-between border-b border-slate-200/80 px-4">
        <NavLink
          to="/workspaces"
          onClick={onCloseMobile}
          className="flex items-center gap-2.5 text-slate-900 focus-visible:outline-none"
        >
          <span className="flex h-7 w-7 items-center justify-center rounded-md bg-indigo-600 text-white shadow-xs">
            <Activity className="h-4 w-4" aria-hidden="true" />
          </span>
          <span className="text-sm font-semibold tracking-tight">DevPulse</span>
        </NavLink>

        <button
          type="button"
          onClick={onCloseMobile}
          aria-label="Close navigation"
          className="rounded-md p-1 text-slate-400 hover:bg-slate-100 hover:text-slate-600 lg:hidden cursor-pointer"
        >
          <X className="h-4 w-4" />
        </button>
      </div>

      {/* Workspace selector */}
      <div className="border-b border-slate-100 p-3">
        <DropdownMenu className="w-full">
          <DropdownMenuTrigger className="flex w-full items-center justify-between rounded-md border border-slate-200/80 bg-slate-50/70 px-2.5 py-2 text-left text-xs transition-colors hover:bg-slate-100/80 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-indigo-500 cursor-pointer">
            <div className="flex min-w-0 items-center gap-2">
              <span className="flex h-5 w-5 shrink-0 items-center justify-center rounded bg-slate-200 text-[10px] font-semibold text-slate-700">
                {getWorkspaceInitials(workspace?.name)}
              </span>
              <span className="truncate font-medium text-slate-700">{selectorLabel}</span>
            </div>
            <ChevronsUpDown className="h-3.5 w-3.5 shrink-0 text-slate-400" aria-hidden="true" />
          </DropdownMenuTrigger>
          <DropdownMenuContent align="left" className="w-56">
            <DropdownMenuLabel>Workspaces</DropdownMenuLabel>
            {workspaces && workspaces.length > 0 ? (
              <div className="max-h-48 overflow-y-auto">
                {workspaces.map((item) => (
                  <DropdownMenuItem
                    key={item.id}
                    onClick={() => {
                      navigate(`/workspaces/${item.id}/overview`)
                      onCloseMobile()
                    }}
                    className="justify-between"
                  >
                    <span className="truncate">{item.name}</span>
                    {item.id === workspaceId && (
                      <Check className="h-3.5 w-3.5 shrink-0 text-indigo-600" aria-hidden="true" />
                    )}
                  </DropdownMenuItem>
                ))}
              </div>
            ) : (
              <div className="px-2.5 py-1.5 text-xs text-slate-400">No workspaces available</div>
            )}
            <DropdownMenuSeparator />
            <DropdownMenuItem
              onClick={() => {
                navigate('/workspaces')
                onCloseMobile()
              }}
            >
              <Building2 className="h-3.5 w-3.5 text-slate-400" aria-hidden="true" />
              <span>All workspaces</span>
            </DropdownMenuItem>
          </DropdownMenuContent>
        </DropdownMenu>
      </div>

      {/* Primary navigation */}
      <nav aria-label="Primary" className="flex-1 space-y-6 overflow-y-auto px-3 py-4">
        <div>
          <p className="mb-1.5 px-2.5 text-[11px] font-semibold tracking-wider text-slate-400 uppercase">
            Workspace
          </p>
          <ul className="space-y-0.5">
            {workspaceNavItems.map((item) => {
              const Icon = item.icon
              return (
                <li key={item.to}>
                  <NavLink
                    to={item.to}
                    onClick={onCloseMobile}
                    className={({ isActive }) =>
                      cn(
                        'flex items-center gap-2.5 rounded-md px-2.5 py-1.5 text-sm font-medium transition-colors',
                        isActive
                          ? 'bg-indigo-50/80 text-indigo-700'
                          : 'text-slate-600 hover:bg-slate-100/80 hover:text-slate-900',
                      )
                    }
                  >
                    <Icon className="h-4 w-4 shrink-0" aria-hidden="true" />
                    <span>{item.label}</span>
                  </NavLink>
                </li>
              )
            })}
          </ul>
        </div>

        <div>
          <p className="mb-1.5 px-2.5 text-[11px] font-semibold tracking-wider text-slate-400 uppercase">
            Account
          </p>
          <ul className="space-y-0.5">
            {accountNavItems.map((item) => {
              const Icon = item.icon
              return (
                <li key={item.to}>
                  <NavLink
                    to={item.to}
                    onClick={onCloseMobile}
                    className={({ isActive }) =>
                      cn(
                        'flex items-center gap-2.5 rounded-md px-2.5 py-1.5 text-sm font-medium transition-colors',
                        isActive
                          ? 'bg-indigo-50/80 text-indigo-700'
                          : 'text-slate-600 hover:bg-slate-100/80 hover:text-slate-900',
                      )
                    }
                  >
                    <Icon className="h-4 w-4 shrink-0" aria-hidden="true" />
                    <span>{item.label}</span>
                  </NavLink>
                </li>
              )
            })}
          </ul>
        </div>
      </nav>

      {/* Footer status */}
      <div className="border-t border-slate-100 px-4 py-3">
        <div className="flex items-center justify-between text-[11px] text-slate-400">
          <span>DevPulse v0.1.0</span>
          <span className="rounded bg-slate-100 px-1.5 py-0.5 font-mono text-[10px] text-slate-500">
            Workspace
          </span>
        </div>
      </div>
    </div>
  )

  return (
    <>
      {/* Desktop sidebar */}
      <aside className="hidden lg:fixed lg:inset-y-0 lg:left-0 lg:z-30 lg:block lg:w-60">
        {sidebarContent}
      </aside>

      {/* Mobile drawer */}
      {mobileOpen && (
        <div className="fixed inset-0 z-40 lg:hidden">
          <div
            className="fixed inset-0 bg-slate-900/40 backdrop-blur-[1px]"
            aria-hidden="true"
            onClick={onCloseMobile}
          />
          <aside
            ref={mobileDrawerRef}
            role="dialog"
            aria-modal="true"
            aria-label="Navigation menu"
            tabIndex={-1}
            className="relative z-50 h-full w-64 max-w-[80vw] focus:outline-none"
          >
            {sidebarContent}
          </aside>
        </div>
      )}
    </>
  )
}
