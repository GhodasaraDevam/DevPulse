import assert from 'node:assert/strict'
import { describe, it } from 'node:test'
import {
  ANALYTICS_RELEVANT_EVENT_TYPES,
  AnalyticsInvalidationScheduler,
} from '../src/features/realtime/lib/analytics-invalidation-scheduler.ts'
import type { WorkspaceEventEnvelope } from '../src/features/realtime/lib/workspace-event-contract.ts'
import {
  routeWorkspaceEvent,
  type QueryInvalidator,
} from '../src/features/realtime/lib/workspace-event-router.ts'

const WS_ID = '11111111-1111-1111-1111-111111111111'
const PROJ_A = '33333333-3333-3333-3333-333333333333'
const PROJ_B = '44444444-4444-4444-4444-444444444444'
const ISSUE_ID = '55555555-5555-5555-5555-555555555555'
const SPRINT_ID = '66666666-6666-6666-6666-666666666666'

function makeEnvelope(
  eventType: string,
  payload: Record<string, unknown>,
): WorkspaceEventEnvelope {
  return {
    eventId: crypto.randomUUID(),
    eventType,
    eventVersion: 1,
    aggregateType: 'issue',
    aggregateId: ISSUE_ID,
    workspaceId: WS_ID,
    occurredAt: '2026-12-09T10:00:00Z',
    payload,
  }
}

function makeRecorder() {
  const keys: Array<readonly unknown[]> = []
  const invalidator: QueryInvalidator = {
    invalidateQueries: ({ queryKey }) => {
      keys.push(queryKey)
    },
  }
  return { invalidator, keys }
}

describe('AnalyticsInvalidationScheduler and realtime routing (Phase 16.10D)', () => {
  it('schedules analytics invalidation for all analytics-relevant project events while keeping existing invalidation', async () => {
    for (const eventType of ANALYTICS_RELEVANT_EVENT_TYPES) {
      const { invalidator, keys } = makeRecorder()
      const scheduled: Array<{ ws: string; proj: string }> = []

      await routeWorkspaceEvent(
        makeEnvelope(eventType, {
          workspaceId: WS_ID,
          projectId: PROJ_A,
          issueId: ISSUE_ID,
          sprintId: SPRINT_ID,
        }),
        invalidator,
        {
          schedule: (ws, proj) => scheduled.push({ ws, proj }),
        },
      )

      assert.ok(keys.length > 0, `Expected immediate domain invalidation for ${eventType}`)
      assert.deepEqual(scheduled, [{ ws: WS_ID, proj: PROJ_A }])
    }
  })

  it('does not schedule analytics invalidation for comments, attachments, github, workspace, or unknown events', async () => {
    const irrelevant = [
      'WORKSPACE_CREATED',
      'WORKSPACE_UPDATED',
      'WORKSPACE_DELETED',
      'ISSUE_COMMENT_CREATED',
      'ISSUE_COMMENT_UPDATED',
      'ISSUE_COMMENT_DELETED',
      'ISSUE_ATTACHMENT_ADDED',
      'ISSUE_ATTACHMENT_DELETED',
      'GITHUB_ISSUE_REFERENCED',
      'GITHUB_REPOSITORY_CONNECTED',
      'GITHUB_REPOSITORY_DISCONNECTED',
      'UNKNOWN_FUTURE_EVENT',
    ]

    for (const eventType of irrelevant) {
      const { invalidator } = makeRecorder()
      const scheduled: Array<{ ws: string; proj: string }> = []

      await routeWorkspaceEvent(
        makeEnvelope(eventType, {
          workspaceId: WS_ID,
          projectId: PROJ_A,
          issueId: ISSUE_ID,
        }),
        invalidator,
        {
          schedule: (ws, proj) => scheduled.push({ ws, proj }),
        },
      )

      assert.deepEqual(scheduled, [], `Unexpected analytics invalidation for ${eventType}`)
    }
  })

  it('coalesces bursts of events per project and scopes invalidation to the affected project', async () => {
    const { invalidator, keys } = makeRecorder()
    const scheduler = new AnalyticsInvalidationScheduler(invalidator, 25)

    // Burst of 4 events for PROJ_A and 1 event for PROJ_B
    for (const eventType of [
      'ISSUE_CREATED',
      'ISSUE_STATUS_CHANGED',
      'ISSUE_ASSIGNEE_CHANGED',
      'SPRINT_ISSUE_ASSIGNED',
    ]) {
      await routeWorkspaceEvent(
        makeEnvelope(eventType, {
          workspaceId: WS_ID,
          projectId: PROJ_A,
          issueId: ISSUE_ID,
          sprintId: SPRINT_ID,
        }),
        invalidator,
        scheduler,
      )
    }

    await routeWorkspaceEvent(
      makeEnvelope('ISSUE_CREATED', {
        workspaceId: WS_ID,
        projectId: PROJ_B,
        issueId: ISSUE_ID,
      }),
      invalidator,
      scheduler,
    )

    assert.equal(scheduler.getPendingCount(), 2)
    await new Promise((resolve) => setTimeout(resolve, 60))

    assert.equal(scheduler.getPendingCount(), 0)
    const analyticsInvalidations = keys.filter(
      (k) => k[4] === 'analytics',
    )
    assert.deepEqual(analyticsInvalidations, [
      ['workspaces', WS_ID, 'projects', PROJ_A, 'analytics'],
      ['workspaces', WS_ID, 'projects', PROJ_B, 'analytics'],
    ])
  })

  it('cancels pending delayed analytics invalidations on workspace/session cleanup', async () => {
    const { invalidator, keys } = makeRecorder()
    const scheduler = new AnalyticsInvalidationScheduler(invalidator, 30)

    await routeWorkspaceEvent(
      makeEnvelope('ISSUE_STATUS_CHANGED', {
        workspaceId: WS_ID,
        projectId: PROJ_A,
        issueId: ISSUE_ID,
      }),
      invalidator,
      scheduler,
    )

    assert.equal(scheduler.getPendingCount(), 1)
    scheduler.cancelAll()
    assert.equal(scheduler.getPendingCount(), 0)

    await new Promise((resolve) => setTimeout(resolve, 60))
    const analyticsInvalidations = keys.filter((k) => k[4] === 'analytics')
    assert.deepEqual(analyticsInvalidations, [])
  })
})
