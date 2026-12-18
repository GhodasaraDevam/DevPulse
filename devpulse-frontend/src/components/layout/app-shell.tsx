import { useMemo, useRef, useState } from 'react'
import { Outlet, useLocation } from 'react-router-dom'
import { useWorkspaceRealtimeSync } from '@/features/realtime/hooks/use-workspace-realtime'
import { ActiveWorkspaceProvider } from '@/features/workspace/context/active-workspace-context'
import { useActiveWorkspace } from '@/features/workspace/hooks/use-active-workspace'
import type { BreadcrumbItem } from '@/types/common'
import { Sidebar } from './sidebar'
import { Topbar } from './topbar'

function buildBreadcrumbs(
  pathname: string,
  workspaceId: string | null,
  workspaceName: string | undefined,
): BreadcrumbItem[] {
  if (pathname === '/workspaces') {
    return [{ label: 'Workspaces' }]
  }
  if (pathname === '/notifications') {
    return [{ label: 'Notifications' }]
  }
  if (pathname === '/settings') {
    return [{ label: 'Settings' }]
  }

  if (workspaceId) {
    const base: BreadcrumbItem[] = [
      { label: 'Workspaces', href: '/workspaces' },
      {
        label: workspaceName ?? 'Workspace',
        href: `/workspaces/${workspaceId}/overview`,
      },
    ]
    const parts = pathname.split('/').filter(Boolean)
    const subParts = parts.slice(2)
    const firstSegment = subParts[0]
    if (subParts.length === 1 && firstSegment) {
      const formatted = firstSegment.charAt(0).toUpperCase() + firstSegment.slice(1)
      base.push({ label: formatted })
    } else if (subParts.length >= 2 && firstSegment === 'projects') {
      base.push({
        label: 'Projects',
        href: `/workspaces/${workspaceId}/projects`,
      })
      base.push({ label: 'Project details' })
    }
    return base
  }

  return [{ label: 'DevPulse' }]
}

function AppShellLayout() {
  const [mobileOpen, setMobileOpen] = useState(false)
  const mobileMenuTriggerRef = useRef<HTMLButtonElement>(null)
  const location = useLocation()
  const { workspaceId, workspace } = useActiveWorkspace()
  useWorkspaceRealtimeSync(workspaceId)

  const breadcrumbs = useMemo(
    () => buildBreadcrumbs(location.pathname, workspaceId, workspace?.name),
    [location.pathname, workspaceId, workspace?.name],
  )

  return (
    <div className="min-h-screen bg-slate-50 text-slate-900">
      <Sidebar
        mobileOpen={mobileOpen}
        onCloseMobile={() => setMobileOpen(false)}
        returnFocusRef={mobileMenuTriggerRef}
      />

      <div className="flex min-h-screen flex-col lg:pl-60">
        <Topbar
          breadcrumbs={breadcrumbs}
          mobileMenuOpen={mobileOpen}
          mobileMenuTriggerRef={mobileMenuTriggerRef}
          onOpenMobileMenu={() => setMobileOpen(true)}
        />
        <main className="flex-1 px-4 py-6 sm:px-6 lg:px-8">
          <div className="mx-auto max-w-7xl">
            <Outlet />
          </div>
        </main>
      </div>
    </div>
  )
}

export function AppShell() {
  return (
    <ActiveWorkspaceProvider>
      <AppShellLayout />
    </ActiveWorkspaceProvider>
  )
}
