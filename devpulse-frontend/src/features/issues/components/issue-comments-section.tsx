import {
  AlertCircle,
  CheckCircle2,
  ChevronLeft,
  ChevronRight,
  MessageSquare,
  Pencil,
  RefreshCw,
  Trash2,
} from 'lucide-react'
import { useState, type FormEvent, type KeyboardEvent } from 'react'
import {
  Avatar,
  Badge,
  Button,
  EmptyState,
  LoadingState,
  Spinner,
  Textarea,
} from '@/components/ui'
import { useAuth } from '@/features/auth/hooks/use-auth'
import {
  useCreateCommentMutation,
  useDeleteCommentMutation,
  useIssueCommentsQuery,
  useUpdateCommentMutation,
} from '@/features/issues/hooks/use-issues'
import {
  buildCreateCommentPayload,
  buildUpdateCommentPayload,
  canManageComment,
  DEFAULT_COMMENTS_PAGE_SIZE,
  getCommentAuthorInitials,
  getCommentPaginationState,
  getPageAfterCommentDeletion,
  hasCommentContentChanged,
  isCommentEdited,
  ISSUE_COMMENT_MAX_LENGTH,
  validateCommentContent,
} from '@/features/issues/lib/issue-comment-helpers'
import { formatIssueTimestamp } from '@/features/issues/lib/issue-detail-helpers'
import { ConfirmDialog } from '@/features/workspace/components/confirm-dialog'
import { normalizeApiError } from '@/lib/api-error'
import { cn } from '@/lib/utils'
import type { IssueCommentResponse } from '@/types/issue'

export interface IssueCommentsSectionProps {
  workspaceId: string
  projectId: string
  issueId: string
}

function formatCommentPreview(content: string): string {
  const normalized = content.trim().replace(/\s+/g, ' ')
  if (normalized.length <= 80) return normalized
  return `${normalized.slice(0, 77)}...`
}

export function IssueCommentsSection({
  workspaceId,
  projectId,
  issueId,
}: IssueCommentsSectionProps) {
  const { user } = useAuth()
  const scopeKey = `${workspaceId}:${projectId}:${issueId}`
  const [prevScopeKey, setPrevScopeKey] = useState(scopeKey)
  const [page, setPage] = useState(0)

  // Composer state
  const [content, setContent] = useState('')
  const [validationError, setValidationError] = useState<string | null>(null)
  const [submitError, setSubmitError] = useState<string | null>(null)

  // Edit state (at most one comment in edit mode at a time)
  const [editingCommentId, setEditingCommentId] = useState<string | null>(null)
  const [editContent, setEditContent] = useState('')
  const [editValidationError, setEditValidationError] = useState<string | null>(null)
  const [editSubmitError, setEditSubmitError] = useState<string | null>(null)

  // Delete confirmation state
  const [deletingComment, setDeletingComment] = useState<IssueCommentResponse | null>(null)
  const [deleteError, setDeleteError] = useState<string | null>(null)

  // Feedback banner
  const [actionSuccessBanner, setActionSuccessBanner] = useState<string | null>(null)

  const effectivePage = prevScopeKey !== scopeKey ? 0 : page
  if (prevScopeKey !== scopeKey) {
    setPrevScopeKey(scopeKey)
    setPage(0)
    setContent('')
    setValidationError(null)
    setSubmitError(null)
    setEditingCommentId(null)
    setEditContent('')
    setEditValidationError(null)
    setEditSubmitError(null)
    setDeletingComment(null)
    setDeleteError(null)
    setActionSuccessBanner(null)
  }

  const commentsQuery = useIssueCommentsQuery(workspaceId, projectId, issueId, {
    page: effectivePage,
    size: DEFAULT_COMMENTS_PAGE_SIZE,
  })
  const createComment = useCreateCommentMutation(workspaceId, projectId, issueId)
  const updateComment = useUpdateCommentMutation(workspaceId, projectId, issueId)
  const deleteComment = useDeleteCommentMutation(workspaceId, projectId, issueId)

  const pageData = commentsQuery.data
  const comments = pageData?.content ?? []
  const pagination = getCommentPaginationState(pageData, commentsQuery.isFetching)
  const errorMessage = commentsQuery.isError
    ? normalizeApiError(commentsQuery.error).message
    : null

  const isComposerEmpty = content.trim().length === 0
  const isComposerOverLimit = content.length > ISSUE_COMMENT_MAX_LENGTH

  const handleCreateSubmit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    if (createComment.isPending) return

    const error = validateCommentContent(content)
    if (error) {
      setValidationError(error)
      setSubmitError(null)
      return
    }

    setValidationError(null)
    setSubmitError(null)
    setActionSuccessBanner(null)

    try {
      await createComment.mutateAsync(buildCreateCommentPayload(content))
      setContent('')
      setPage(0)
    } catch (err) {
      setSubmitError(normalizeApiError(err).message)
    }
  }

  const handleComposerKeyDown = (event: KeyboardEvent<HTMLTextAreaElement>) => {
    if ((event.metaKey || event.ctrlKey) && event.key === 'Enter') {
      event.preventDefault()
      if (!createComment.isPending && !isComposerEmpty) {
        event.currentTarget.form?.requestSubmit()
      }
    }
  }

  const handleStartEdit = (comment: IssueCommentResponse) => {
    if (updateComment.isPending || deleteComment.isPending || deletingComment) return
    setEditingCommentId(comment.id)
    setEditContent(comment.content)
    setEditValidationError(null)
    setEditSubmitError(null)
    setActionSuccessBanner(null)
  }

  const handleCancelEdit = () => {
    if (updateComment.isPending) return
    setEditingCommentId(null)
    setEditContent('')
    setEditValidationError(null)
    setEditSubmitError(null)
  }

  const handleSaveEdit = async (
    event: FormEvent<HTMLFormElement>,
    comment: IssueCommentResponse,
  ) => {
    event.preventDefault()
    if (updateComment.isPending || deleteComment.isPending) return

    const error = validateCommentContent(editContent)
    if (error) {
      setEditValidationError(error)
      setEditSubmitError(null)
      return
    }

    if (!hasCommentContentChanged(comment.content, editContent)) {
      return
    }

    setEditValidationError(null)
    setEditSubmitError(null)
    setActionSuccessBanner(null)

    try {
      await updateComment.mutateAsync({
        commentId: comment.id,
        request: buildUpdateCommentPayload(editContent),
      })
      setEditingCommentId(null)
      setEditContent('')
      setActionSuccessBanner('Comment updated')
    } catch (err) {
      setEditSubmitError(normalizeApiError(err).message)
    }
  }

  const handleRequestDelete = (comment: IssueCommentResponse) => {
    if (
      updateComment.isPending ||
      deleteComment.isPending ||
      editingCommentId === comment.id
    ) {
      return
    }
    setDeleteError(null)
    setActionSuccessBanner(null)
    setDeletingComment(comment)
  }

  const handleConfirmDelete = async () => {
    if (!deletingComment || deleteComment.isPending || updateComment.isPending) return

    setDeleteError(null)
    try {
      await deleteComment.mutateAsync(deletingComment.id)
      const nextPage = getPageAfterCommentDeletion(effectivePage, comments.length)
      setDeletingComment(null)
      setPage(nextPage)
      setActionSuccessBanner('Comment deleted')
    } catch (err) {
      setDeleteError(normalizeApiError(err).message)
    }
  }

  return (
    <section
      aria-labelledby="issue-comments-heading"
      className="space-y-4 border-t border-slate-100 pt-4"
    >
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex items-center gap-2">
          <h3
            id="issue-comments-heading"
            className="flex items-center gap-1.5 text-xs font-medium uppercase tracking-wide text-slate-400"
          >
            <MessageSquare className="h-3.5 w-3.5" aria-hidden="true" />
            Comments
          </h3>
          {pageData && (
            <Badge variant="outline" className="text-[11px] font-medium text-slate-600">
              {pageData.totalElements}
            </Badge>
          )}
        </div>

        {commentsQuery.isFetching && !commentsQuery.isLoading && (
          <span className="inline-flex items-center gap-1.5 text-[11px] text-slate-500">
            <Spinner size="sm" />
            <span>Updating...</span>
          </span>
        )}
      </div>

      {actionSuccessBanner && (
        <div
          role="status"
          className="flex items-center gap-2 rounded-md border border-emerald-200 bg-emerald-50 px-3 py-2 text-xs font-medium text-emerald-800"
        >
          <CheckCircle2 className="h-3.5 w-3.5 shrink-0 text-emerald-600" aria-hidden="true" />
          <span>{actionSuccessBanner}</span>
        </div>
      )}

      {commentsQuery.isLoading ? (
        <LoadingState label="Loading comments..." className="py-6" />
      ) : commentsQuery.isError ? (
        <div
          role="alert"
          className="flex flex-col items-start justify-between gap-3 rounded-md border border-rose-200 bg-rose-50/70 p-3 text-xs text-rose-800 sm:flex-row sm:items-center"
        >
          <div className="flex items-start gap-2">
            <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-rose-600" aria-hidden="true" />
            <div className="space-y-0.5">
              <p className="font-medium text-rose-900">Unable to load comments</p>
              <p className="text-rose-700">{errorMessage}</p>
            </div>
          </div>
          <Button
            type="button"
            variant="secondary"
            size="sm"
            onClick={() => void commentsQuery.refetch()}
            isLoading={commentsQuery.isFetching}
            disabled={commentsQuery.isFetching}
          >
            <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
            Retry
          </Button>
        </div>
      ) : comments.length === 0 ? (
        <EmptyState
          icon={MessageSquare}
          headingLevel="h3"
          title="No comments yet"
          description="No comments have been posted on this issue yet."
          className="py-8"
        />
      ) : (
        <div className="space-y-3">
          <ul className="space-y-2.5" aria-label="Issue comments">
            {comments.map((comment) => {
              const isAuthor = canManageComment(user?.id, comment.authorId)
              const edited = isCommentEdited(comment)
              const isEditingThis = editingCommentId === comment.id
              const isSavingThis = isEditingThis && updateComment.isPending
              const isDeletingThis =
                deletingComment?.id === comment.id && deleteComment.isPending
              const isEditUnchanged = !hasCommentContentChanged(comment.content, editContent)
              const isEditEmpty = editContent.trim().length === 0
              const isEditOverLimit = editContent.length > ISSUE_COMMENT_MAX_LENGTH

              return (
                <li
                  key={comment.id}
                  className="rounded-md border border-slate-200/80 bg-slate-50/40 p-3"
                >
                  <div className="flex flex-wrap items-start justify-between gap-2">
                    <div className="flex min-w-0 items-center gap-2.5">
                      <Avatar
                        size="sm"
                        alt={comment.authorName}
                        fallback={getCommentAuthorInitials(comment.authorName)}
                      />
                      <div className="min-w-0">
                        <div className="flex flex-wrap items-center gap-x-2 gap-y-0.5">
                          <span className="truncate text-xs font-semibold text-slate-900">
                            {comment.authorName}
                          </span>
                          <span className="text-[11px] text-slate-500">
                            {formatIssueTimestamp(comment.createdAt)}
                          </span>
                          {edited && (
                            <span className="text-[11px] italic text-slate-400">
                              (edited)
                            </span>
                          )}
                        </div>
                      </div>
                    </div>

                    {isAuthor && !isEditingThis && (
                      <div className="flex items-center gap-1">
                        <Button
                          type="button"
                          variant="ghost"
                          size="sm"
                          disabled={
                            updateComment.isPending ||
                            deleteComment.isPending ||
                            Boolean(deletingComment)
                          }
                          onClick={() => handleStartEdit(comment)}
                          aria-label={`Edit comment by ${comment.authorName}`}
                          className="h-7 px-2 text-[11px] text-slate-600"
                        >
                          <Pencil className="h-3 w-3" aria-hidden="true" />
                          Edit
                        </Button>
                        <Button
                          type="button"
                          variant="ghost"
                          size="sm"
                          disabled={
                            updateComment.isPending ||
                            deleteComment.isPending ||
                            isDeletingThis
                          }
                          onClick={() => handleRequestDelete(comment)}
                          aria-label={`Delete comment by ${comment.authorName}`}
                          className="h-7 px-2 text-[11px] text-rose-600 hover:bg-rose-50 hover:text-rose-700"
                        >
                          <Trash2 className="h-3 w-3" aria-hidden="true" />
                          Delete
                        </Button>
                      </div>
                    )}
                  </div>

                  {isEditingThis ? (
                    <form
                      onSubmit={(event) => void handleSaveEdit(event, comment)}
                      noValidate
                      className="mt-2.5 space-y-2"
                    >
                      <div className="flex items-center justify-between gap-2">
                        <label
                          htmlFor={`edit-comment-${comment.id}`}
                          className="text-xs font-medium text-slate-700"
                        >
                          Edit comment
                        </label>
                        <span
                          className={cn(
                            'text-[11px]',
                            isEditOverLimit ? 'font-medium text-rose-600' : 'text-slate-400',
                          )}
                        >
                          {editContent.length.toLocaleString()} /{' '}
                          {ISSUE_COMMENT_MAX_LENGTH.toLocaleString()}
                        </span>
                      </div>

                      <Textarea
                        id={`edit-comment-${comment.id}`}
                        value={editContent}
                        onChange={(event) => {
                          const nextValue = event.target.value
                          setEditContent(nextValue)
                          if (editValidationError) {
                            setEditValidationError(validateCommentContent(nextValue))
                          }
                          if (editSubmitError) {
                            setEditSubmitError(null)
                          }
                        }}
                        error={editValidationError ?? undefined}
                        disabled={isSavingThis}
                        rows={3}
                        autoFocus
                      />

                      {editSubmitError && (
                        <div
                          role="alert"
                          className="flex items-start gap-2 rounded-md border border-rose-200 bg-rose-50 px-3 py-2 text-xs text-rose-700"
                        >
                          <AlertCircle className="mt-0.5 h-3.5 w-3.5 shrink-0" aria-hidden="true" />
                          <span>{editSubmitError}</span>
                        </div>
                      )}

                      <div className="flex flex-wrap items-center justify-end gap-2">
                        <Button
                          type="button"
                          variant="secondary"
                          size="sm"
                          onClick={handleCancelEdit}
                          disabled={isSavingThis}
                        >
                          Cancel
                        </Button>
                        <Button
                          type="submit"
                          size="sm"
                          isLoading={isSavingThis}
                          disabled={isSavingThis || isEditEmpty || isEditUnchanged}
                        >
                          {isSavingThis ? 'Saving...' : 'Save'}
                        </Button>
                      </div>
                    </form>
                  ) : (
                    <p className="mt-2 whitespace-pre-wrap break-words text-sm leading-relaxed text-slate-700">
                      {comment.content}
                    </p>
                  )}
                </li>
              )
            })}
          </ul>

          {pageData && (
            <div className="flex flex-wrap items-center justify-between gap-2 border-t border-slate-100 pt-3">
              <p className="text-xs text-slate-500">
                Page {pagination.currentPage} of {pagination.totalPages} ({pageData.totalElements}{' '}
                {pageData.totalElements === 1 ? 'comment' : 'comments'})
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

      <form
        onSubmit={handleCreateSubmit}
        noValidate
        className="space-y-2.5 border-t border-slate-100 pt-3"
      >
        <div className="flex items-center justify-between gap-2">
          <label
            htmlFor="issue-comment-composer"
            className="block text-xs font-medium text-slate-700"
          >
            Add a comment
          </label>
          <span
            id="issue-comment-composer-count"
            className={cn(
              'text-[11px]',
              isComposerOverLimit ? 'font-medium text-rose-600' : 'text-slate-400',
            )}
          >
            {content.length.toLocaleString()} / {ISSUE_COMMENT_MAX_LENGTH.toLocaleString()}
          </span>
        </div>

        <Textarea
          id="issue-comment-composer"
          placeholder="Write a comment..."
          value={content}
          onChange={(event) => {
            const nextValue = event.target.value
            setContent(nextValue)
            if (validationError) {
              setValidationError(validateCommentContent(nextValue))
            }
            if (submitError) {
              setSubmitError(null)
            }
          }}
          onKeyDown={handleComposerKeyDown}
          error={validationError ?? undefined}
          disabled={createComment.isPending}
          aria-describedby={
            submitError
              ? 'issue-comment-composer-count issue-comment-composer-submit-error'
              : 'issue-comment-composer-count'
          }
          rows={3}
        />

        {submitError && (
          <div
            id="issue-comment-composer-submit-error"
            role="alert"
            className="flex items-start gap-2 rounded-md border border-rose-200 bg-rose-50 px-3 py-2 text-xs text-rose-700"
          >
            <AlertCircle className="mt-0.5 h-3.5 w-3.5 shrink-0" aria-hidden="true" />
            <span>{submitError}</span>
          </div>
        )}

        <div className="flex flex-wrap items-center justify-between gap-2">
          <span className="text-[11px] text-slate-400">
            Press Ctrl+Enter or Cmd+Enter to submit
          </span>
          <Button
            type="submit"
            size="sm"
            isLoading={createComment.isPending}
            disabled={createComment.isPending || isComposerEmpty}
          >
            {createComment.isPending ? 'Adding comment...' : 'Add comment'}
          </Button>
        </div>
      </form>

      {deletingComment && (
        <ConfirmDialog
          open={Boolean(deletingComment)}
          onOpenChange={(nextOpen) => {
            if (!nextOpen && !deleteComment.isPending) {
              setDeletingComment(null)
              setDeleteError(null)
            }
          }}
          title="Delete comment"
          description={`Permanently delete comment "${formatCommentPreview(deletingComment.content)}"? This action cannot be undone.`}
          confirmLabel="Delete comment"
          confirmVariant="danger"
          isPending={deleteComment.isPending}
          errorMessage={deleteError}
          onConfirm={handleConfirmDelete}
        />
      )}
    </section>
  )
}
