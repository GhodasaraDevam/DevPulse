import type {
  CreateIssueCommentRequest,
  IssueCommentPageResponse,
  IssueCommentResponse,
  UpdateIssueCommentRequest,
} from '@/types/issue'

export const ISSUE_COMMENT_MAX_LENGTH = 10000
export const DEFAULT_COMMENTS_PAGE_SIZE = 20

export function validateCommentContent(content: string): string | null {
  const trimmed = content.trim()
  if (!trimmed) {
    return 'Comment content is required'
  }
  if (content.length > ISSUE_COMMENT_MAX_LENGTH) {
    return 'Comment content must not exceed 10000 characters'
  }
  return null
}

export function buildCreateCommentPayload(content: string): CreateIssueCommentRequest {
  return { content: content.trim() }
}

export function buildUpdateCommentPayload(content: string): UpdateIssueCommentRequest {
  return { content: content.trim() }
}

export function hasCommentContentChanged(
  originalContent: string,
  draftContent: string,
): boolean {
  return originalContent.trim() !== draftContent.trim()
}

export function getPageAfterCommentDeletion(
  currentPage: number,
  currentItemCountOnPage: number,
): number {
  if (currentPage > 0 && currentItemCountOnPage <= 1) {
    return currentPage - 1
  }
  return Math.max(0, currentPage)
}

export function isCommentEdited(
  comment: Pick<IssueCommentResponse, 'createdAt' | 'updatedAt'>,
): boolean {
  if (comment.updatedAt === comment.createdAt) {
    return false
  }
  const createdMs = Date.parse(comment.createdAt)
  const updatedMs = Date.parse(comment.updatedAt)
  if (!Number.isNaN(createdMs) && !Number.isNaN(updatedMs)) {
    return updatedMs !== createdMs
  }
  return comment.updatedAt !== comment.createdAt
}

export function getCommentAuthorInitials(authorName: string | null | undefined): string {
  if (!authorName) return '?'
  const parts = authorName.trim().split(/\s+/).filter(Boolean)
  if (parts.length === 0) return '?'
  if (parts.length === 1) {
    return parts[0]!.slice(0, 2).toUpperCase()
  }
  const first = parts[0]?.[0] ?? ''
  const last = parts[parts.length - 1]?.[0] ?? ''
  return `${first}${last}`.toUpperCase() || '?'
}

export function canManageComment(
  currentUserId: string | null | undefined,
  commentAuthorId: string | null | undefined,
): boolean {
  return Boolean(currentUserId && commentAuthorId && currentUserId === commentAuthorId)
}

export interface CommentPaginationState {
  currentPage: number
  totalPages: number
  canGoPrevious: boolean
  canGoNext: boolean
}

export function getCommentPaginationState(
  pageData: Pick<IssueCommentPageResponse, 'page' | 'totalPages' | 'first' | 'last'> | undefined,
  isFetching: boolean,
): CommentPaginationState {
  if (!pageData) {
    return {
      currentPage: 1,
      totalPages: 1,
      canGoPrevious: false,
      canGoNext: false,
    }
  }
  const totalPages = Math.max(pageData.totalPages, 1)
  return {
    currentPage: pageData.page + 1,
    totalPages,
    canGoPrevious: !pageData.first && pageData.page > 0 && !isFetching,
    canGoNext: !pageData.last && pageData.page + 1 < pageData.totalPages && !isFetching,
  }
}
