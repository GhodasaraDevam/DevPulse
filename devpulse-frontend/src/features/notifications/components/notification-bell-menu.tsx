import {
  AlertCircle,
  Bell,
  CheckCircle2,
  MessageSquare,
  PlayCircle,
  RefreshCw,
  UserCheck,
  type LucideIcon,
} from 'lucide-react'
import { useEffect, useRef, useState } from 'react'
import { useLocation, useNavigate } from 'react-router-dom'
import { Badge, Button, EmptyState, LoadingState, Tooltip } from '@/components/ui'
import { useAuth } from '@/features/auth/hooks/use-auth'
import { formatIssueTimestamp } from '@/features/issues/lib/issue-detail-helpers'
import {
  useMarkNotificationReadMutation,
  useNotificationsQuery,
  useUnreadNotificationCountQuery,
} from '@/features/notifications/hooks/use-notifications'
import {
  executeNotificationBellSelection,
  formatUnreadCountBadge,
  getNotificationTypePresentation,
  isNotificationUnread,
  shouldCloseNotificationDropdownOnKeyDown,
  type NotificationIconKey,
} from '@/features/notifications/lib/notification-helpers'
import { normalizeApiError } from '@/lib/api-error'
import { cn } from '@/lib/utils'
import type { NotificationResponse } from '@/types/notification'

const DROPDOWN_PAGE_SIZE = 5

const NOTIFICATION_ICON_MAP: Record<NotificationIconKey, LucideIcon> = {
  'user-check': UserCheck,
  'message-square': MessageSquare,
  'play-circle': PlayCircle,
  'check-circle-2': CheckCircle2,
  bell: Bell,
}

export function NotificationBellMenu() {
  const navigate = useNavigate()
  const location = useLocation()
  const { isAuthenticated } = useAuth()
  const [open, setOpen] = useState(false)
  const [markReadError, setMarkReadError] = useState<string | null>(null)
  const [prevPathname, setPrevPathname] = useState(location.pathname)
  const [prevAuth, setPrevAuth] = useState(isAuthenticated)
  const containerRef = useRef<HTMLDivElement>(null)

  if (prevPathname !== location.pathname || prevAuth !== isAuthenticated) {
    setPrevPathname(location.pathname)
    setPrevAuth(isAuthenticated)
    if (open) {
      setOpen(false)
      setMarkReadError(null)
    }
  }

  const unreadCountQuery = useUnreadNotificationCountQuery()
  const notificationsQuery = useNotificationsQuery({ page: 0, size: DROPDOWN_PAGE_SIZE })
  const markRead = useMarkNotificationReadMutation()

  const unreadCount = unreadCountQuery.data?.unreadCount ?? 0
  const badgeText = formatUnreadCountBadge(unreadCount)
  const notifications = notificationsQuery.data?.content ?? []

  useEffect(() => {
    if (!open) return

    const handleClickOutside = (event: MouseEvent) => {
      if (containerRef.current && !containerRef.current.contains(event.target as Node)) {
        setOpen(false)
      }
    }

    const handleKeyDown = (event: KeyboardEvent) => {
      if (shouldCloseNotificationDropdownOnKeyDown(event.key)) {
        setOpen(false)
      }
    }

    document.addEventListener('mousedown', handleClickOutside)
    document.addEventListener('keydown', handleKeyDown)
    return () => {
      document.removeEventListener('mousedown', handleClickOutside)
      document.removeEventListener('keydown', handleKeyDown)
    }
  }, [open])

  const handleNotificationClick = async (notification: NotificationResponse) => {
    await executeNotificationBellSelection({
      notification,
      isPending: markRead.isPending,
      markAsRead: (id) => markRead.mutateAsync(id),
      onError: setMarkReadError,
      onNavigate: (targetPath) => {
        setOpen(false)
        navigate(targetPath)
      },
    })
  }

  const bellAriaLabel = badgeText
    ? `Notifications (${unreadCount} unread)`
    : 'Notifications'

  return (
    <div ref={containerRef} className="relative">
      <Tooltip content="Notifications" side="bottom">
        <button
          type="button"
          onClick={() => {
            setMarkReadError(null)
            setOpen((prev) => !prev)
          }}
          aria-label={bellAriaLabel}
          aria-expanded={open}
          aria-haspopup="dialog"
          className="relative flex h-8 w-8 items-center justify-center rounded-md text-slate-500 transition-colors hover:bg-slate-100 hover:text-slate-900 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-indigo-500 cursor-pointer"
        >
          <Bell className="h-4 w-4" aria-hidden="true" />
          {badgeText && (
            <span
              aria-hidden="true"
              className="absolute -right-1 -top-1 flex h-4 min-w-4 items-center justify-center rounded-full bg-indigo-600 px-1 text-[10px] font-semibold leading-none text-white"
            >
              {badgeText}
            </span>
          )}
        </button>
      </Tooltip>

      {open && (
        <div
          role="dialog"
          aria-label="Notifications panel"
          className="absolute right-0 z-50 mt-1.5 w-80 overflow-hidden rounded-lg border border-slate-200 bg-white shadow-lg sm:w-96"
        >
          <div className="flex items-center justify-between border-b border-slate-100 px-3.5 py-2.5">
            <div className="flex items-center gap-2">
              <span className="text-xs font-semibold text-slate-900">Notifications</span>
              {badgeText && (
                <Badge variant="default" className="text-[10px]">
                  {badgeText} unread
                </Badge>
              )}
            </div>
            <button
              type="button"
              onClick={() => {
                setOpen(false)
                navigate('/notifications')
              }}
              className="text-xs font-medium text-indigo-600 hover:text-indigo-700 focus-visible:outline-none focus-visible:underline cursor-pointer"
            >
              View all
            </button>
          </div>

          {markReadError && (
            <div
              role="alert"
              className="flex items-start gap-2 border-b border-rose-200 bg-rose-50 px-3.5 py-2 text-xs text-rose-700"
            >
              <AlertCircle className="mt-0.5 h-3.5 w-3.5 shrink-0" aria-hidden="true" />
              <span>{markReadError}</span>
            </div>
          )}

          <div className="max-h-96 overflow-y-auto">
            {notificationsQuery.isLoading ? (
              <LoadingState label="Loading notifications..." className="py-8" />
            ) : notificationsQuery.isError ? (
              <div className="flex flex-col items-center gap-2.5 px-4 py-6 text-center">
                <AlertCircle className="h-5 w-5 text-rose-500" aria-hidden="true" />
                <p className="text-xs text-slate-600">
                  {normalizeApiError(notificationsQuery.error).message}
                </p>
                <Button
                  type="button"
                  variant="secondary"
                  size="sm"
                  onClick={() => void notificationsQuery.refetch()}
                  isLoading={notificationsQuery.isFetching}
                >
                  <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
                  Retry
                </Button>
              </div>
            ) : notifications.length === 0 ? (
              <EmptyState
                icon={Bell}
                title="No notifications"
                description="You're all caught up."
                className="border-0 py-8"
              />
            ) : (
              <ul className="divide-y divide-slate-100" aria-label="Recent notifications">
                {notifications.map((notification) => {
                  const presentation = getNotificationTypePresentation(
                    notification.notificationType,
                  )
                  const Icon = NOTIFICATION_ICON_MAP[presentation.icon] ?? Bell
                  const unread = isNotificationUnread(notification)

                  return (
                    <li key={notification.id}>
                      <button
                        type="button"
                        onClick={() => void handleNotificationClick(notification)}
                        className={cn(
                          'flex w-full items-start gap-2.5 px-3.5 py-2.5 text-left transition-colors hover:bg-slate-50 focus-visible:bg-slate-50 focus-visible:outline-none cursor-pointer',
                          unread && 'bg-indigo-50/40',
                        )}
                      >
                        <span
                          className={cn(
                            'mt-0.5 flex h-7 w-7 shrink-0 items-center justify-center rounded-md border',
                            unread
                              ? 'border-indigo-200 bg-indigo-50 text-indigo-600'
                              : 'border-slate-200 bg-slate-50 text-slate-500',
                          )}
                          aria-hidden="true"
                        >
                          <Icon className="h-3.5 w-3.5" />
                        </span>

                        <div className="min-w-0 flex-1 space-y-0.5">
                          <div className="flex items-center justify-between gap-2">
                            <span
                              className={cn(
                                'truncate text-xs',
                                unread
                                  ? 'font-semibold text-slate-900'
                                  : 'font-medium text-slate-700',
                              )}
                            >
                              {notification.title}
                            </span>
                            {unread && (
                              <span
                                aria-label="Unread"
                                className="h-2 w-2 shrink-0 rounded-full bg-indigo-600"
                              />
                            )}
                          </div>
                          <p className="line-clamp-2 break-words text-xs text-slate-600">
                            {notification.message}
                          </p>
                          <div className="flex items-center justify-between gap-2 pt-0.5 text-[11px] text-slate-400">
                            <span>{formatIssueTimestamp(notification.createdAt)}</span>
                            <span className="uppercase tracking-wide">
                              {notification.resourceType}
                            </span>
                          </div>
                        </div>
                      </button>
                    </li>
                  )
                })}
              </ul>
            )}
          </div>

          <div className="border-t border-slate-100 bg-slate-50/60 px-3.5 py-2">
            <Button
              type="button"
              variant="ghost"
              size="sm"
              className="w-full justify-center text-xs"
              onClick={() => {
                setOpen(false)
                navigate('/notifications')
              }}
            >
              Open notifications page
            </Button>
          </div>
        </div>
      )}
    </div>
  )
}
