import { LogOut, Menu, Search, Settings, User } from 'lucide-react'
import { useState, type RefObject } from 'react'
import { useNavigate } from 'react-router-dom'
import { Breadcrumbs } from '@/components/shared/breadcrumbs'
import {
  Avatar,
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuLabel,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from '@/components/ui'
import { useAuth } from '@/features/auth/hooks/use-auth'
import { NotificationBellMenu } from '@/features/notifications/components/notification-bell-menu'
import { getInitials } from '@/lib/utils'
import type { BreadcrumbItem } from '@/types/common'

export interface TopbarProps {
  breadcrumbs: BreadcrumbItem[]
  onOpenMobileMenu: () => void
  mobileMenuOpen?: boolean
  mobileMenuTriggerRef?: RefObject<HTMLButtonElement | null>
}

export function Topbar({
  breadcrumbs,
  onOpenMobileMenu,
  mobileMenuOpen,
  mobileMenuTriggerRef,
}: TopbarProps) {
  const navigate = useNavigate()
  const { user, logout } = useAuth()
  const [isLoggingOut, setIsLoggingOut] = useState(false)

  const handleLogout = async () => {
    if (isLoggingOut) return
    setIsLoggingOut(true)
    try {
      await logout()
      navigate('/login', { replace: true })
    } finally {
      setIsLoggingOut(false)
    }
  }

  return (
    <header className="sticky top-0 z-20 flex h-14 items-center justify-between gap-4 border-b border-slate-200/80 bg-white/95 px-4 backdrop-blur-xs sm:px-6">
      <div className="flex min-w-0 flex-1 items-center gap-3">
        <button
          ref={mobileMenuTriggerRef}
          type="button"
          onClick={onOpenMobileMenu}
          aria-label="Open navigation menu"
          aria-expanded={mobileMenuOpen}
          className="shrink-0 rounded-md p-1.5 text-slate-500 hover:bg-slate-100 hover:text-slate-900 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-indigo-500 lg:hidden cursor-pointer"
        >
          <Menu className="h-5 w-5" />
        </button>
        <Breadcrumbs items={breadcrumbs} />
      </div>

      <div className="flex shrink-0 items-center gap-2 sm:gap-3">
        {/* Search placeholder */}
        <div className="relative hidden sm:block">
          <button
            type="button"
            disabled
            aria-label="Search (available in a later milestone)"
            className="flex h-8 w-56 items-center justify-between rounded-md border border-slate-200 bg-slate-50/70 px-2.5 text-xs text-slate-400 cursor-not-allowed"
          >
            <span className="flex items-center gap-2">
              <Search className="h-3.5 w-3.5" aria-hidden="true" />
              <span>Search issues, projects...</span>
            </span>
            <kbd className="rounded border border-slate-200 bg-white px-1.5 py-0.5 font-mono text-[10px] text-slate-400">
              ⌘K
            </kbd>
          </button>
        </div>

        {/* Notifications bell & dropdown */}
        <NotificationBellMenu />

        {/* User profile menu */}
        <DropdownMenu>
          <DropdownMenuTrigger
            aria-label="User menu"
            className="flex items-center gap-2 rounded-full p-0.5 transition-colors hover:bg-slate-100 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-indigo-500 cursor-pointer"
          >
            <Avatar size="sm" fallback={getInitials(user?.fullName, 'DP')} />
          </DropdownMenuTrigger>
          <DropdownMenuContent align="right" className="w-56">
            <DropdownMenuLabel>
              <div className="flex flex-col">
                <span className="truncate text-xs font-medium text-slate-900">
                  {user?.fullName ?? 'Authenticated User'}
                </span>
                <span className="truncate text-[11px] font-normal text-slate-400">
                  {user?.email ?? ''}
                </span>
              </div>
            </DropdownMenuLabel>
            <DropdownMenuSeparator />
            <DropdownMenuItem onClick={() => navigate('/settings')}>
              <User className="h-3.5 w-3.5 text-slate-400" />
              <span>Profile &amp; Account</span>
            </DropdownMenuItem>
            <DropdownMenuItem onClick={() => navigate('/settings')}>
              <Settings className="h-3.5 w-3.5 text-slate-400" />
              <span>Settings</span>
            </DropdownMenuItem>
            <DropdownMenuSeparator />
            <DropdownMenuItem onClick={handleLogout} disabled={isLoggingOut}>
              <LogOut className="h-3.5 w-3.5 text-slate-400" />
              <span>{isLoggingOut ? 'Signing out...' : 'Sign out'}</span>
            </DropdownMenuItem>
          </DropdownMenuContent>
        </DropdownMenu>
      </div>
    </header>
  )
}
