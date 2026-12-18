import assert from 'node:assert/strict'
import { describe, it } from 'node:test'
import {
  ACTIVITY_TYPE_PRESENTATION,
  getActivityPaginationState,
  getActivityTypePresentation,
  resolveActivityActorName,
} from '../src/features/issues/lib/issue-activity-helpers.ts'
import type { IssueActivityType } from '../src/types/issue.ts'

const ALL_ACTIVITY_TYPES: IssueActivityType[] = [
  'ISSUE_CREATED',
  'ISSUE_UPDATED',
  'PRIORITY_CHANGED',
  'ASSIGNEE_CHANGED',
  'DUE_DATE_CHANGED',
  'STATUS_CHANGED',
  'LABEL_ADDED',
  'LABEL_REMOVED',
  'COMMENT_ADDED',
  'COMMENT_UPDATED',
  'COMMENT_DELETED',
  'SPRINT_ASSIGNED',
  'SPRINT_REMOVED',
  'ATTACHMENT_ADDED',
  'ATTACHMENT_DELETED',
  'GITHUB_COMMIT_LINKED',
  'GITHUB_PULL_REQUEST_OPENED',
  'GITHUB_PULL_REQUEST_UPDATED',
  'GITHUB_PULL_REQUEST_MERGED',
]

describe('issue activity helpers (Phase 16.6E)', () => {
  it('maps all 19 backend activity types to readable labels and icons', () => {
    assert.equal(Object.keys(ACTIVITY_TYPE_PRESENTATION).length, 19)

    for (const type of ALL_ACTIVITY_TYPES) {
      const presentation = getActivityTypePresentation(type)
      assert.ok(presentation.label.length > 0, `Expected label for ${type}`)
      assert.ok(presentation.icon.length > 0, `Expected icon for ${type}`)
      assert.notEqual(presentation.label, type, `Expected human label for ${type}`)
    }
  })

  it('degrades gracefully for unknown future activity types', () => {
    assert.deepEqual(getActivityTypePresentation('FUTURE_WORKFLOW_EVENT'), {
      label: 'FUTURE_WORKFLOW_EVENT',
      icon: 'activity',
    })
    assert.deepEqual(getActivityTypePresentation(''), {
      label: 'Activity',
      icon: 'activity',
    })
  })

  it('uses backend-provided actorName for null actorId without inventing identity', () => {
    assert.equal(resolveActivityActorName('System', null), 'System')
    assert.equal(resolveActivityActorName('GitHub Integration', null), 'GitHub Integration')
    assert.equal(resolveActivityActorName(null, null), 'System')
    assert.equal(resolveActivityActorName('  ', null), 'System')
    assert.equal(resolveActivityActorName('Alice Johnson', 'user-1'), 'Alice Johnson')
    assert.equal(resolveActivityActorName(null, 'user-1'), 'Unknown member')
  })

  it('computes activity pagination boundaries accurately', () => {
    assert.deepEqual(getActivityPaginationState(undefined, false), {
      currentPage: 1,
      totalPages: 1,
      canGoPrevious: false,
      canGoNext: false,
    })

    assert.deepEqual(
      getActivityPaginationState({ page: 0, totalPages: 2, first: true, last: false }, false),
      {
        currentPage: 1,
        totalPages: 2,
        canGoPrevious: false,
        canGoNext: true,
      },
    )

    assert.deepEqual(
      getActivityPaginationState({ page: 1, totalPages: 2, first: false, last: true }, false),
      {
        currentPage: 2,
        totalPages: 2,
        canGoPrevious: true,
        canGoNext: false,
      },
    )

    assert.deepEqual(
      getActivityPaginationState({ page: 1, totalPages: 3, first: false, last: false }, true),
      {
        currentPage: 2,
        totalPages: 3,
        canGoPrevious: false,
        canGoNext: false,
      },
    )
  })
})
