import type { IFrame } from '@stomp/stompjs'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { AnalyticsInvalidationScheduler } from '@/features/realtime/lib/analytics-invalidation-scheduler'
import { EventDeduplicator } from '@/features/realtime/lib/event-deduplicator'
import { processWorkspaceMessage } from '@/features/realtime/hooks/use-workspace-realtime'
import { WebSocketManager } from '@/api/websocket-manager'

const WS_ID = '11111111-1111-1111-1111-111111111111'
const OTHER_WS_ID = '99999999-9999-9999-9999-999999999999'
const PROJ_ID = '22222222-2222-2222-2222-222222222222'
const DEFECT_ID = '33333333-3333-3333-3333-333333333333'

function makeEvent(
  eventType: string,
  overrides: Partial<{
    eventId: string
    workspaceId: string
    payload: Record<string, unknown>
  }> = {},
): string {
  return JSON.stringify({
    eventId: overrides.eventId ?? '44444444-4444-4444-4444-444444444444',
    eventType,
    eventVersion: 1,
    aggregateType: 'defect',
    aggregateId: DEFECT_ID,
    workspaceId: overrides.workspaceId ?? WS_ID,
    occurredAt: '2027-01-02T12:00:00Z',
    payload: overrides.payload ?? {
      defectId: DEFECT_ID,
      workspaceId: WS_ID,
      projectId: PROJ_ID,
    },
  })
}

describe('defect real-time WebSocket invalidation', () => {
  afterEach(() => {
    vi.useRealTimers()
  })

  it('invalidates list, detail, activities, and debounces QA analytics on lifecycle events', async () => {
    vi.useFakeTimers()
    const invalidateQueries = vi.fn()
    const invalidator = { invalidateQueries }
    const dedup = new EventDeduplicator()
    const scheduler = new AnalyticsInvalidationScheduler(invalidator, 2500)

    await processWorkspaceMessage(
      makeEvent('DEFECT_STATUS_CHANGED', { eventId: 'evt-1' }),
      WS_ID,
      dedup,
      invalidator,
      scheduler,
    )

    expect(invalidateQueries).toHaveBeenCalledWith({
      queryKey: ['defects', WS_ID, 'list'],
    })
    expect(invalidateQueries).toHaveBeenCalledWith({
      queryKey: ['defects', WS_ID, 'detail', DEFECT_ID],
    })
    expect(invalidateQueries).toHaveBeenCalledWith({
      queryKey: ['defects', WS_ID, 'activities', DEFECT_ID],
    })

    // QA analytics invalidation is debounced (prevents request storms on bursts)
    expect(
      invalidateQueries.mock.calls.filter(([arg]) => arg.queryKey[0] === 'qa-analytics'),
    ).toHaveLength(0)

    await processWorkspaceMessage(
      makeEvent('DEFECT_ASSIGNEE_CHANGED', { eventId: 'evt-2' }),
      WS_ID,
      dedup,
      invalidator,
      scheduler,
    )
    expect(scheduler.getPendingCount()).toBe(1)

    vi.advanceTimersByTime(2500)
    const qaCalls = invalidateQueries.mock.calls.filter(
      ([arg]) => arg.queryKey[0] === 'qa-analytics',
    )
    expect(qaCalls).toHaveLength(1)
    expect(qaCalls[0]?.[0]).toEqual({ queryKey: ['qa-analytics', WS_ID] })
    scheduler.cancelAll()
  })

  it('routes comment, attachment, and duplicate events to targeted query keys', async () => {
    const invalidateQueries = vi.fn()
    const dedup = new EventDeduplicator()

    await processWorkspaceMessage(
      makeEvent('DEFECT_COMMENT_CREATED', { eventId: 'evt-c' }),
      WS_ID,
      dedup,
      { invalidateQueries },
    )
    expect(invalidateQueries).toHaveBeenCalledWith({
      queryKey: ['defects', WS_ID, 'comments', DEFECT_ID],
    })

    await processWorkspaceMessage(
      makeEvent('DEFECT_ATTACHMENT_ADDED', { eventId: 'evt-a' }),
      WS_ID,
      dedup,
      { invalidateQueries },
    )
    expect(invalidateQueries).toHaveBeenCalledWith({
      queryKey: ['defects', WS_ID, 'attachments', DEFECT_ID],
    })

    await processWorkspaceMessage(
      makeEvent('DEFECT_DUPLICATED', { eventId: 'evt-d' }),
      WS_ID,
      dedup,
      { invalidateQueries },
    )
    expect(invalidateQueries).toHaveBeenCalledWith({
      queryKey: ['defects', WS_ID, 'links', DEFECT_ID],
    })
  })

  it('deduplicates repeated eventIds and rejects cross-workspace events', async () => {
    const invalidateQueries = vi.fn()
    const dedup = new EventDeduplicator()
    const raw = makeEvent('DEFECT_ARCHIVED', { eventId: 'dup-1' })

    await processWorkspaceMessage(raw, WS_ID, dedup, { invalidateQueries })
    const countAfterFirst = invalidateQueries.mock.calls.length
    expect(countAfterFirst).toBeGreaterThan(0)

    await processWorkspaceMessage(raw, WS_ID, dedup, { invalidateQueries })
    expect(invalidateQueries).toHaveBeenCalledTimes(countAfterFirst)

    // Cross-workspace message MUST be ignored
    await processWorkspaceMessage(
      makeEvent('DEFECT_CREATED', { eventId: 'cross-ws', workspaceId: OTHER_WS_ID }),
      WS_ID,
      dedup,
      { invalidateQueries },
    )
    expect(invalidateQueries).toHaveBeenCalledTimes(countAfterFirst)
  })

  it('clears pending debounced QA analytics invalidations on cancelAll (unmount cleanup)', () => {
    vi.useFakeTimers()
    const invalidateQueries = vi.fn()
    const scheduler = new AnalyticsInvalidationScheduler({ invalidateQueries }, 2500)

    scheduler.scheduleQa(WS_ID)
    expect(scheduler.getPendingCount()).toBe(1)
    scheduler.cancelAll()
    expect(scheduler.getPendingCount()).toBe(0)

    vi.advanceTimersByTime(5000)
    expect(invalidateQueries).not.toHaveBeenCalled()
  })

  it('avoids duplicate STOMP subscriptions and cleans up on unsubscribe', () => {
    const unsubscribeMock = vi.fn()
    const subscribeMock = vi.fn(() => ({ id: 'sub-1', unsubscribe: unsubscribeMock }))
    const fakeClient = {
      active: false,
      connected: false,
      connectHeaders: {} as Record<string, string>,
      onConnect: undefined as ((frame: IFrame) => void) | undefined,
      activate() {
        this.active = true
        this.connected = true
        this.onConnect?.({ command: 'CONNECTED', headers: {}, body: '' } as IFrame)
      },
      async deactivate() {
        this.active = false
        this.connected = false
      },
      subscribe: subscribeMock,
    }

    const manager = new WebSocketManager({
      brokerURL: 'ws://localhost:5173/ws',
      getAccessToken: () => 'test-token',
      getSessionEpoch: () => 1,
      createClient: (config) => {
        fakeClient.onConnect = config.onConnect
        return fakeClient
      },
    })

    const destination = `/topic/workspaces/${WS_ID}/events`
    const off1 = manager.subscribe(destination, vi.fn())
    const off2 = manager.subscribe(destination, vi.fn())
    manager.connect()

    expect(subscribeMock).toHaveBeenCalledTimes(1)
    expect(manager.getActiveSubscriptionCount()).toBe(1)

    off1()
    expect(unsubscribeMock).not.toHaveBeenCalled()
    off2()
    expect(unsubscribeMock).toHaveBeenCalledTimes(1)
    expect(manager.getActiveSubscriptionCount()).toBe(0)
  })
})
