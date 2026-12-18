import {
  AlertCircle,
  ArrowUpRight,
  Bell,
  Check,
  CheckCheck,
  CheckCircle2,
  ChevronLeft,
  ChevronRight,
  MessageSquare,
  PlayCircle,
  RefreshCw,
  UserCheck,
  type LucideIcon,
} from 'lucide-react'
import { useState } from 'react'
import { Link } from 'react-router-dom'
import { PageHeader } from '@/components/shared/page-header'
import {
  Badge,
  Button,
  Card,
  CardContent,
  EmptyState,
  LoadingState,
  Spinner,
} from '@/components/ui'
import { formatIssueTimestamp } from '@/features/issues/lib/issue-detail-helpers'
import {
  useMarkAllNotificationsReadMutation,
  useMarkNotificationReadMutation,
  useNotificationsQuery,
  useUnreadNotificationCountQuery,
} from '@/features/notifications/hooks/use-notifications'
import {
  getNotificationPaginationState,
  getNotificationTypePresentation,
  isNotificationUnread,
  resolveNotificationTargetPath,
  type NotificationIconKey,
} from '@/features/notifications/lib/notification-helpers'
import { normalizeApiError } from '@/lib/api-error'
import { cn } from '@/lib/utils'

const PAGE_SIZE = 20

const NOTIFICATION_ICON_MAP: Record<NotificationIconKey, LucideIcon> = {
  'user-check': UserCheck,
  'message-square': MessageSquare,
  'play-circle': PlayCircle,
  'check-circle-2': CheckCircle2,
  bell: Bell,
}

export function NotificationsPage() {
  const [page, setPage] = useState(0)
  const [unreadOnly, setUnreadOnly] = useState(false)
  const [pendingNotificationId, setPendingNotificationId] = useState<string | null>(null)
  const [mutationError, setMutationError] = useState<string | null>(null)
  const [successBanner, setSuccessBanner] = useState<string | null>(null)

  const notificationsQuery = useNotificationsQuery({
    page,
    size: PAGE_SIZE,
    unreadOnly: unreadOnly ? true : undefined,
  })
  const unreadCountQuery = useUnreadNotificationCountQuery()
  const markRead = useMarkNotificationReadMutation()
  const markAllRead = useMarkAllNotificationsReadMutation()

  const pageData = notificationsQuery.data
  const notifications = pageData?.content ?? []
  const unreadCount = unreadCountQuery.data?.unreadCount ?? 0
  const pagination = getNotificationPaginationState(pageData, notificationsQuery.isFetching)

  const handleFilterChange = (nextUnreadOnly: boolean) => {
    if (unreadOnly === nextUnreadOnly) return
    setUnreadOnly(nextUnreadOnly)
    setPage(0)
    setMutationError(null)
    setSuccessBanner(null)
  }

  const handleMarkAsRead = async (notificationId: string) => {
    if (markRead.isPending || markAllRead.isPending) return
    setPendingNotificationId(notificationId)
    setMutationError(null)
    setSuccessBanner(null)
    try {
      await markRead.mutateAsync(notificationId)
    } catch (error) {
      setMutationError(normalizeApiError(error).message)
    } finally {
      setPendingNotificationId(null)
    }
  }

  const handleMarkAllAsRead = async () => {
    if (markAllRead.isPending || markRead.isPending || unreadCount === 0) return
    setMutationError(null)
    setSuccessBanner(null)
    try {
      await markAllRead.mutateAsync()
      setSuccessBanner('All notifications marked as read')
    } catch (error) {
      setMutationError(normalizeApiError(error).message)
    }
  }

  return (
    <div className="space-y-6">
      <PageHeader
        title="Notifications"
        description="Updates for issue assignments, comments, and sprint lifecycle events."
        actions={
          <div className="flex flex-wrap items-center gap-2">
            <div
              role="group"
              aria-label="Filter notifications"
              className="inline-flex rounded-md border border-slate-200 bg-white p-0.5 shadow-2xs"
            >
              <button
                type="button"
                aria-pressed={!unreadOnly}
                onClick={() => handleFilterChange(false)}
                className={cn(
                  'rounded px-2.5 py-1 text-xs font-medium transition-colors cursor-pointer',
                  !unreadOnly
                    ? 'bg-slate-900 text-white'
                    : 'text-slate-600 hover:text-slate-900',
                )}
              >
                All
              </button>
              <button
                type="button"
                aria-pressed={unreadOnly}
                onClick={() => handleFilterChange(true)}
                className={cn(
                  'rounded px-2.5 py-1 text-xs font-medium transition-colors cursor-pointer',
                  unreadOnly
                    ? 'bg-slate-900 text-white'
                    : 'text-slate-600 hover:text-slate-900',
                )}
              >
                Unread{unreadCount > 0 ? ` (${unreadCount})` : ''}
              </button>
            </div>

            <Button
              type="button"
              variant="secondary"
              size="sm"
              disabled={markAllRead.isPending || markRead.isPending || unreadCount === 0}
              isLoading={markAllRead.isPending}
              onClick={() => void handleMarkAllAsRead()}
            >
              <CheckCheck className="h-3.5 w-3.5" aria-hidden="true" />
              Mark all as read
            </Button>
          </div>
        }
      />

      {successBanner && (
        <div
          role="status"
          className="flex items-center gap-2 rounded-md border border-emerald-200 bg-emerald-50 px-3 py-2 text-xs font-medium text-emerald-800"
        >
          <CheckCircle2 className="h-4 w-4 shrink-0 text-emerald-600" aria-hidden="true" />
          <span>{successBanner}</span>
        </div>
      )}

      {mutationError && (
        <div
          role="alert"
          className="flex items-start gap-2 rounded-md border border-rose-200 bg-rose-50 px-3 py-2 text-xs text-rose-700"
        >
          <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
          <span>{mutationError}</span>
        </div>
      )}

      {notificationsQuery.isLoading ? (
        <LoadingState label="Loading notifications..." />
      ) : notificationsQuery.isError ? (
        <div
          role="alert"
          className="flex flex-col items-start justify-between gap-3 rounded-lg border border-rose-200 bg-rose-50/70 p-4 text-xs text-rose-800 sm:flex-row sm:items-center"
        >
          <div className="flex items-start gap-2.5">
            <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-rose-600" aria-hidden="true" />
            <div className="space-y-0.5">
              <p className="font-semibold text-rose-900">Unable to load notifications</p>
              <p className="text-rose-700">{normalizeApiError(notificationsQuery.error).message}</p>
            </div>
          </div>
          <Button
            type="button"
            variant="secondary"
            size="sm"
            onClick={() => void notificationsQuery.refetch()}
            isLoading={notificationsQuery.isFetching}
            disabled={notificationsQuery.isFetching}
          >
            <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
            Retry
          </Button>
        </div>
      ) : notifications.length === 0 ? (
        <EmptyState
          icon={Bell}
          title={unreadOnly ? 'No unread notifications' : 'No notifications'}
          description={
            unreadOnly
              ? 'You have read all your notifications.'
              : 'Notifications for issue assignments, comments, and sprints will appear here.'
          }
          action={
            unreadOnly ? (
              <Button type="button" variant="secondary" size="sm" onClick={() => handleFilterChange(false)}>
                Show all notifications
              </Button>
            ) : undefined
          }
        />
      ) : (
        <div className="space-y-3">
          {notificationsQuery.isFetching && !notificationsQuery.isLoading && (
            <div className="flex items-center justify-end gap-1.5 text-xs text-slate-500">
              <Spinner size="sm" />
              <span>Updating...</span>
            </div>
          )}

          <ul className="space-y-2.5" aria-label="Notifications list">
            {notifications.map((notification) => {
              const presentation = getNotificationTypePresentation(notification.notificationType)
              const Icon = NOTIFICATION_ICON_MAP[presentation.icon] ?? Bell
              const unread = isNotificationUnread(notification)
              const targetPath = resolveNotificationTargetPath(notification)
              const hasResourceLink = targetPath !== '/notifications'
              const isMarkingThis =
                markRead.isPending && pendingNotificationId === notification.id

              return (
                <li key={notification.id}>
                  <Card
                    className={cn(
                      'transition-colors',
                      unread && 'border-indigo-200/90 bg-indigo-50/30',
                    )}
                  >
                    <CardContent className="flex flex-col gap-3 p-4 sm:flex-row sm:items-start sm:justify-between">
                      <div className="flex min-w-0 items-start gap-3">
                        <span
                          className={cn(
                            'mt-0.5 flex h-8 w-8 shrink-0 items-center justify-center rounded-md border',
                            unread
                              ? 'border-indigo-200 bg-indigo-50 text-indigo-600'
                              : 'border-slate-200 bg-slate-50 text-slate-500',
                          )}
                          aria-hidden="true"
                        >
                          <Icon className="h-4 w-4" />
                        </span>

                        <div className="min-w-0 space-y-1">
                          <div className="flex flex-wrap items-center gap-2">
                            <span
                              className={cn(
                                'text-sm',
                                unread
                                  ? 'font-semibold text-slate-900'
                                  : 'font-medium text-slate-800',
                              )}
                            >
                              {notification.title}
                            </span>
                            <Badge variant="outline" className="text-[10px]">
                              {presentation.label}
                            </Badge>
                            {unread && (
                              <Badge variant="default" className="text-[10px]">
                                Unread
                              </Badge>
                            )}
                          </div>

                          <p className="whitespace-pre-wrap break-words text-xs leading-relaxed text-slate-600">
                            {notification.message}
                          </p>

                          <div className="flex flex-wrap items-center gap-3 pt-0.5 text-[11px] text-slate-500">
                            <span>{formatIssueTimestamp(notification.createdAt)}</span>
                            <span className="uppercase tracking-wide text-slate-400">
                              {notification.resourceType}
                            </span>
                            {hasResourceLink && (
                              <Link
                                to={targetPath}
                                onClick={() => {
                                  if (unread && !markRead.isPending) {
                                    void markRead.mutateAsync(notification.id).catch(() => {})
                                  }
                                }}
                                className="inline-flex items-center gap-1 font-medium text-indigo-600 hover:text-indigo-700 hover:underline"
                              >
                                <span>
                                  {notification.resourceType === 'ISSUE'
                                    ? 'View issues'
                                    : 'View sprints'}
                                </span>
                                <ArrowUpRight className="h-3 w-3" aria-hidden="true" />
                              </Link>
                            )}
                          </div>
                        </div>
                      </div>

                      {unread && (
                        <div className="flex shrink-0 items-center sm:pl-2">
                          <Button
                            type="button"
                            variant="secondary"
                            size="sm"
                            disabled={markRead.isPending || markAllRead.isPending}
                            isLoading={isMarkingThis}
                            onClick={() => void handleMarkAsRead(notification.id)}
                          >
                            <Check className="h-3.5 w-3.5" aria-hidden="true" />
                            Mark as read
                          </Button>
                        </div>
                      )}
                    </CardContent>
                  </Card>
                </li>
              )
            })}
          </ul>

          {pageData && (
            <div className="flex flex-wrap items-center justify-between gap-3 border-t border-slate-200/80 pt-4">
              <p className="text-xs text-slate-500">
                Page {pagination.currentPage} of {pagination.totalPages} ({pageData.totalElements}{' '}
                {pageData.totalElements === 1 ? 'notification' : 'notifications'})
              </p>
              <div className="flex items-center gap-2">
                <Button
                  type="button"
                  variant="secondary"
                  size="sm"
                  disabled={!pagination.canGoPrevious}
                  onClick={() => setPage((prev) => Math.max(0, prev - 1))}
                >
                  <ChevronLeft className="h-3.5 w-3.5" aria-hidden="true" />
                  Previous
                </Button>
                <Button
                  type="button"
                  variant="secondary"
                  size="sm"
                  disabled={!pagination.canGoNext}
                  onClick={() => setPage((prev) => prev + 1)}
                >
                  Next
                  <ChevronRight className="h-3.5 w-3.5" aria-hidden="true" />
                </Button>
              </div>
            </div>
          )}
        </div>
      )}
    </div>
  )
}
