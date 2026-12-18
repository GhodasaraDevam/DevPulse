import {
  Activity,
  AlertCircle,
  ArrowRightCircle,
  Calendar,
  ChevronLeft,
  ChevronRight,
  Flag,
  GitCommitHorizontal,
  GitMerge,
  GitPullRequest,
  History,
  MessageSquare,
  MessageSquareDiff,
  MessageSquareX,
  Milestone,
  Paperclip,
  Pencil,
  PlusCircle,
  RefreshCw,
  Tag,
  UserCheck,
  type LucideIcon,
} from 'lucide-react'
import { useState } from 'react'
import { Avatar, Badge, Button, EmptyState, LoadingState, Spinner } from '@/components/ui'
import { useIssueActivitiesQuery } from '@/features/issues/hooks/use-issues'
import {
  DEFAULT_ACTIVITIES_PAGE_SIZE,
  getActivityPaginationState,
  getActivityTypePresentation,
  resolveActivityActorName,
  type ActivityIconKey,
} from '@/features/issues/lib/issue-activity-helpers'
import { getCommentAuthorInitials } from '@/features/issues/lib/issue-comment-helpers'
import { formatIssueTimestamp } from '@/features/issues/lib/issue-detail-helpers'
import { normalizeApiError } from '@/lib/api-error'

export interface IssueActivityTimelineProps {
  workspaceId: string
  projectId: string
  issueId: string
}

const ACTIVITY_ICON_MAP: Record<ActivityIconKey, LucideIcon> = {
  'plus-circle': PlusCircle,
  pencil: Pencil,
  flag: Flag,
  'user-check': UserCheck,
  calendar: Calendar,
  'arrow-right-circle': ArrowRightCircle,
  tag: Tag,
  'message-square': MessageSquare,
  'message-square-diff': MessageSquareDiff,
  'message-square-x': MessageSquareX,
  milestone: Milestone,
  paperclip: Paperclip,
  'git-commit': GitCommitHorizontal,
  'git-pull-request': GitPullRequest,
  'git-merge': GitMerge,
  activity: Activity,
}

export function IssueActivityTimeline({
  workspaceId,
  projectId,
  issueId,
}: IssueActivityTimelineProps) {
  const scopeKey = `${workspaceId}:${projectId}:${issueId}`
  const [prevScopeKey, setPrevScopeKey] = useState(scopeKey)
  const [page, setPage] = useState(0)

  const effectivePage = prevScopeKey !== scopeKey ? 0 : page
  if (prevScopeKey !== scopeKey) {
    setPrevScopeKey(scopeKey)
    setPage(0)
  }

  const activitiesQuery = useIssueActivitiesQuery(workspaceId, projectId, issueId, {
    page: effectivePage,
    size: DEFAULT_ACTIVITIES_PAGE_SIZE,
  })

  const pageData = activitiesQuery.data
  const activities = pageData?.content ?? []
  const pagination = getActivityPaginationState(pageData, activitiesQuery.isFetching)
  const errorMessage = activitiesQuery.isError
    ? normalizeApiError(activitiesQuery.error).message
    : null

  return (
    <section
      aria-labelledby="issue-activity-heading"
      className="space-y-3 border-t border-slate-100 pt-4"
    >
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex items-center gap-2">
          <h3
            id="issue-activity-heading"
            className="flex items-center gap-1.5 text-xs font-medium uppercase tracking-wide text-slate-400"
          >
            <History className="h-3.5 w-3.5" aria-hidden="true" />
            Activity
          </h3>
          {pageData && (
            <Badge variant="outline" className="text-[11px] font-medium text-slate-600">
              {pageData.totalElements}
            </Badge>
          )}
        </div>

        {activitiesQuery.isFetching && !activitiesQuery.isLoading && (
          <span className="inline-flex items-center gap-1.5 text-[11px] text-slate-500">
            <Spinner size="sm" />
            <span>Updating...</span>
          </span>
        )}
      </div>

      {activitiesQuery.isLoading ? (
        <LoadingState label="Loading activity..." className="py-6" />
      ) : activitiesQuery.isError ? (
        <div
          role="alert"
          className="flex flex-col items-start justify-between gap-3 rounded-md border border-rose-200 bg-rose-50/70 p-3 text-xs text-rose-800 sm:flex-row sm:items-center"
        >
          <div className="flex items-start gap-2">
            <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-rose-600" aria-hidden="true" />
            <div className="space-y-0.5">
              <p className="font-medium text-rose-900">Unable to load activity</p>
              <p className="text-rose-700">{errorMessage}</p>
            </div>
          </div>
          <Button
            type="button"
            variant="secondary"
            size="sm"
            onClick={() => void activitiesQuery.refetch()}
            isLoading={activitiesQuery.isFetching}
            disabled={activitiesQuery.isFetching}
          >
            <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
            Retry
          </Button>
        </div>
      ) : activities.length === 0 ? (
        <EmptyState
          icon={History}
          headingLevel="h3"
          title="No activity yet"
          description="No activity events have been recorded for this issue yet."
          className="py-8"
        />
      ) : (
        <div className="space-y-3">
          <ol className="relative space-y-3 pl-5" aria-label="Issue activity timeline">
            <span
              className="absolute bottom-2 left-[11px] top-2 w-px bg-slate-200"
              aria-hidden="true"
            />
            {activities.map((activity) => {
              const presentation = getActivityTypePresentation(activity.activityType)
              const Icon = ACTIVITY_ICON_MAP[presentation.icon] ?? Activity
              const actorName = resolveActivityActorName(activity.actorName, activity.actorId)

              return (
                <li key={activity.id} className="relative">
                  <span
                    className="absolute -left-5 top-2 flex h-6 w-6 items-center justify-center rounded-full border border-slate-200 bg-white text-slate-500 shadow-2xs"
                    aria-hidden="true"
                  >
                    <Icon className="h-3 w-3" />
                  </span>

                  <div className="rounded-md border border-slate-200/80 bg-slate-50/40 p-3">
                    <div className="flex flex-wrap items-center justify-between gap-2">
                      <div className="flex min-w-0 items-center gap-2">
                        <Avatar
                          size="xs"
                          alt={actorName}
                          fallback={getCommentAuthorInitials(actorName)}
                        />
                        <span className="truncate text-xs font-semibold text-slate-900">
                          {actorName}
                        </span>
                        <Badge variant="outline" className="text-[10px] font-medium text-slate-600">
                          {presentation.label}
                        </Badge>
                      </div>
                      <span className="text-[11px] text-slate-500">
                        {formatIssueTimestamp(activity.createdAt)}
                      </span>
                    </div>

                    {activity.description && (
                      <p className="mt-1.5 whitespace-pre-wrap break-words text-xs leading-relaxed text-slate-700">
                        {activity.description}
                      </p>
                    )}
                  </div>
                </li>
              )
            })}
          </ol>

          {pageData && (
            <div className="flex flex-wrap items-center justify-between gap-2 border-t border-slate-100 pt-3">
              <p className="text-xs text-slate-500">
                Page {pagination.currentPage} of {pagination.totalPages} ({pageData.totalElements}{' '}
                {pageData.totalElements === 1 ? 'event' : 'events'})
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
    </section>
  )
}
