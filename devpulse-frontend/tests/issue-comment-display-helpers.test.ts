import assert from 'node:assert/strict'
import { describe, it } from 'node:test'
import {
  buildCreateCommentPayload,
  buildUpdateCommentPayload,
  canManageComment,
  getCommentAuthorInitials,
  getCommentPaginationState,
  getPageAfterCommentDeletion,
  hasCommentContentChanged,
  isCommentEdited,
  ISSUE_COMMENT_MAX_LENGTH,
  validateCommentContent,
} from '../src/features/issues/lib/issue-comment-helpers.ts'
import { formatIssueTimestamp } from '../src/features/issues/lib/issue-detail-helpers.ts'

describe('issue comment display helpers (Phase 16.6C)', () => {
  it('enforces strict author-only ownership visibility', () => {
    assert.equal(canManageComment('user-1', 'user-1'), true)
    assert.equal(canManageComment('user-1', 'user-2'), false)
    assert.equal(canManageComment(null, 'user-1'), false)
    assert.equal(canManageComment(undefined, 'user-1'), false)
    assert.equal(canManageComment('user-1', null), false)
    assert.equal(canManageComment('', 'user-1'), false)
  })

  it('derives avatar initials from authorName', () => {
    assert.equal(getCommentAuthorInitials('Alice Johnson'), 'AJ')
    assert.equal(getCommentAuthorInitials('Alice Marie Johnson'), 'AJ')
    assert.equal(getCommentAuthorInitials('Alice'), 'AL')
    assert.equal(getCommentAuthorInitials('  alice   smith  '), 'AS')
    assert.equal(getCommentAuthorInitials('a'), 'A')
    assert.equal(getCommentAuthorInitials(''), '?')
    assert.equal(getCommentAuthorInitials('   '), '?')
    assert.equal(getCommentAuthorInitials(null), '?')
    assert.equal(getCommentAuthorInitials(undefined), '?')
  })

  it('formats comment timestamps and handles invalid/empty values', () => {
    assert.equal(formatIssueTimestamp(null), '—')
    assert.equal(formatIssueTimestamp(undefined), '—')
    assert.equal(formatIssueTimestamp('not-a-date'), '—')
    const formatted = formatIssueTimestamp('2026-12-06T10:15:00Z')
    assert.notEqual(formatted, '—')
    assert.ok(formatted.includes('2026'))
  })

  it('detects edited indicator accurately including equivalent ISO offsets', () => {
    assert.equal(
      isCommentEdited({
        createdAt: '2026-12-06T10:00:00Z',
        updatedAt: '2026-12-06T10:00:00.000Z',
      }),
      false,
    )
    assert.equal(
      isCommentEdited({
        createdAt: '2026-12-06T10:00:00Z',
        updatedAt: '2026-12-06T10:00:01Z',
      }),
      true,
    )
  })

  it('computes pagination boundary state cleanly', () => {
    assert.deepEqual(getCommentPaginationState(undefined, false), {
      currentPage: 1,
      totalPages: 1,
      canGoPrevious: false,
      canGoNext: false,
    })

    // Single page
    assert.deepEqual(
      getCommentPaginationState({ page: 0, totalPages: 1, first: true, last: true }, false),
      {
        currentPage: 1,
        totalPages: 1,
        canGoPrevious: false,
        canGoNext: false,
      },
    )

    // First of 3 pages
    assert.deepEqual(
      getCommentPaginationState({ page: 0, totalPages: 3, first: true, last: false }, false),
      {
        currentPage: 1,
        totalPages: 3,
        canGoPrevious: false,
        canGoNext: true,
      },
    )

    // Middle page
    assert.deepEqual(
      getCommentPaginationState({ page: 1, totalPages: 3, first: false, last: false }, false),
      {
        currentPage: 2,
        totalPages: 3,
        canGoPrevious: true,
        canGoNext: true,
      },
    )

    // Last page
    assert.deepEqual(
      getCommentPaginationState({ page: 2, totalPages: 3, first: false, last: true }, false),
      {
        currentPage: 3,
        totalPages: 3,
        canGoPrevious: true,
        canGoNext: false,
      },
    )

    // Disables both while fetching
    assert.deepEqual(
      getCommentPaginationState({ page: 1, totalPages: 3, first: false, last: false }, true),
      {
        currentPage: 2,
        totalPages: 3,
        canGoPrevious: false,
        canGoNext: false,
      },
    )
  })

  it('validates and builds comment creation payloads without extra or null fields', () => {
    assert.equal(validateCommentContent('   \t\n '), 'Comment content is required')
    assert.equal(validateCommentContent('a'.repeat(ISSUE_COMMENT_MAX_LENGTH)), null)
    assert.equal(
      validateCommentContent('a'.repeat(ISSUE_COMMENT_MAX_LENGTH + 1)),
      'Comment content must not exceed 10000 characters',
    )

    const payload = buildCreateCommentPayload('  First comment\nwith line break  ')
    assert.deepEqual(payload, { content: 'First comment\nwith line break' })
    assert.deepEqual(Object.keys(payload), ['content'])
  })

  it('detects unchanged trimmed content and builds trimmed edit payloads', () => {
    assert.equal(hasCommentContentChanged('Hello world', 'Hello world'), false)
    assert.equal(hasCommentContentChanged('Hello world', '  Hello world  '), false)
    assert.equal(hasCommentContentChanged('Hello world', 'Updated world'), true)

    const editPayload = buildUpdateCommentPayload('  Updated comment  ')
    assert.deepEqual(editPayload, { content: 'Updated comment' })
    assert.deepEqual(Object.keys(editPayload), ['content'])
  })

  it('recovers pagination page when deleting the last item on a non-first page', () => {
    assert.equal(getPageAfterCommentDeletion(0, 1), 0)
    assert.equal(getPageAfterCommentDeletion(0, 5), 0)
    assert.equal(getPageAfterCommentDeletion(2, 1), 1)
    assert.equal(getPageAfterCommentDeletion(2, 3), 2)
    assert.equal(getPageAfterCommentDeletion(1, 0), 0)
  })
})
