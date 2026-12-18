import assert from 'node:assert/strict'
import { describe, it } from 'node:test'
import type { IFrame, IMessage, StompConfig, StompSubscription } from '@stomp/stompjs'
import {
  WebSocketManager,
  type StompClientLike,
  type StompMessageHandler,
} from '../src/api/websocket-manager.ts'
import { EventDeduplicator } from '../src/features/realtime/lib/event-deduplicator.ts'
import { parseRealtimeNotificationMessage } from '../src/features/realtime/lib/notification-message-contract.ts'
import {
  processRealtimeNotificationMessage,
  USER_NOTIFICATIONS_DESTINATION,
} from '../src/features/realtime/lib/notification-realtime-handler.ts'
import type { AuthResponse } from '../src/types/auth.ts'

const NOTIF_ID = '11111111-1111-1111-1111-111111111111'
const WS_ID = '22222222-2222-2222-2222-222222222222'
const RES_ID = '33333333-3333-3333-3333-333333333333'

function makeNotificationJson(overrides: Record<string, unknown> = {}): string {
  return JSON.stringify({
    id: NOTIF_ID,
    workspaceId: WS_ID,
    notificationType: 'ISSUE_ASSIGNED',
    title: 'Issue assigned to you',
    message: 'You were assigned to PROJ-1',
    resourceType: 'ISSUE',
    resourceId: RES_ID,
    isRead: false,
    readAt: null,
    createdAt: '2026-12-07T10:00:00Z',
    ...overrides,
  })
}

class MockNotificationStompClient implements StompClientLike {
  active = false
  connected = false
  connectHeaders: Record<string, string> = {}
  beforeConnect?: StompConfig['beforeConnect']
  onConnect?: StompConfig['onConnect']
  onDisconnect?: StompConfig['onDisconnect']
  onStompError?: StompConfig['onStompError']
  onWebSocketClose?: StompConfig['onWebSocketClose']
  onWebSocketError?: StompConfig['onWebSocketError']

  subscribedDestinations: string[] = []
  unsubscribedDestinations: string[] = []
  private readonly handlers = new Map<string, StompMessageHandler>()

  constructor(config: StompConfig) {
    this.beforeConnect = config.beforeConnect
    this.onConnect = config.onConnect
    this.onDisconnect = config.onDisconnect
    this.onStompError = config.onStompError
    this.onWebSocketClose = config.onWebSocketClose
    this.onWebSocketError = config.onWebSocketError
  }

  activate(): void {
    this.active = true
  }

  async deactivate(): Promise<void> {
    this.active = false
    this.connected = false
  }

  subscribe(destination: string, callback: StompMessageHandler): StompSubscription {
    this.subscribedDestinations.push(destination)
    this.handlers.set(destination, callback)
    return {
      id: `sub-${destination}`,
      unsubscribe: () => {
        this.unsubscribedDestinations.push(destination)
        this.handlers.delete(destination)
      },
    }
  }

  async simulateConnect(): Promise<void> {
    await this.beforeConnect?.(this as never)
    this.connected = true
    this.onConnect?.({} as IFrame)
  }

  simulateClose(): void {
    this.connected = false
    this.onWebSocketClose?.({} as CloseEvent)
  }

  simulateMessage(destination: string, body: string): void {
    this.handlers.get(destination)?.({ body, headers: {} } as unknown as IMessage)
  }
}

function makeAuthResponse(): AuthResponse {
  return {
    accessToken: 'token-1',
    tokenType: 'Bearer',
    expiresIn: 900,
    user: {
      id: 'user-1',
      email: 'alice@devpulse.local',
      fullName: 'Alice',
      createdAt: '2026-12-07T00:00:00Z',
    },
  }
}

describe('realtime notification message contract (Phase 16.7D3)', () => {
  it('parses a valid backend NotificationResponse including nullable workspaceId and readAt', () => {
    const parsed = parseRealtimeNotificationMessage(
      makeNotificationJson({
        workspaceId: null,
        readAt: null,
        createdAt: '2026-12-07T10:00:00.123456Z',
      }),
    )
    assert.ok(parsed)
    assert.equal(parsed.id, NOTIF_ID)
    assert.equal(parsed.workspaceId, null)
    assert.equal(parsed.notificationType, 'ISSUE_ASSIGNED')
    assert.equal(parsed.resourceType, 'ISSUE')
    assert.equal(parsed.resourceId, RES_ID)
    assert.equal(parsed.isRead, false)
    assert.equal(parsed.readAt, null)
  })

  it('rejects malformed JSON, missing fields, unsupported types, and invalid IDs/timestamps', () => {
    assert.equal(parseRealtimeNotificationMessage('{bad json'), null)
    assert.equal(parseRealtimeNotificationMessage('null'), null)
    assert.equal(parseRealtimeNotificationMessage('[]'), null)

    // Invalid UUIDs
    assert.equal(parseRealtimeNotificationMessage(makeNotificationJson({ id: 'bad-id' })), null)
    assert.equal(
      parseRealtimeNotificationMessage(makeNotificationJson({ resourceId: 'bad-res' })),
      null,
    )
    assert.equal(
      parseRealtimeNotificationMessage(makeNotificationJson({ workspaceId: 'bad-ws' })),
      null,
    )

    // Unsupported notificationType & resourceType
    assert.equal(
      parseRealtimeNotificationMessage(makeNotificationJson({ notificationType: 'UNKNOWN' })),
      null,
    )
    assert.equal(
      parseRealtimeNotificationMessage(makeNotificationJson({ resourceType: 'PROJECT' })),
      null,
    )

    // Missing/blank title or message, invalid isRead, invalid timestamps
    assert.equal(parseRealtimeNotificationMessage(makeNotificationJson({ title: '  ' })), null)
    assert.equal(parseRealtimeNotificationMessage(makeNotificationJson({ message: '' })), null)
    assert.equal(parseRealtimeNotificationMessage(makeNotificationJson({ isRead: 'false' })), null)
    assert.equal(
      parseRealtimeNotificationMessage(makeNotificationJson({ createdAt: 'not-a-date' })),
      null,
    )
    assert.equal(
      parseRealtimeNotificationMessage(makeNotificationJson({ readAt: '2026-12-07' })),
      null,
    )
  })
})

describe('realtime notification invalidation and session safety (Phase 16.7D3)', () => {
  it('invalidates the active user list and unread-count keys and ignores malformed or duplicate messages', async () => {
    const dedup = new EventDeduplicator()
    const invalidated: Array<readonly unknown[]> = []
    const invalidator = {
      invalidateQueries: ({ queryKey }: { queryKey: readonly unknown[] }) => {
        invalidated.push(queryKey)
      },
    }

    // Malformed message -> no invalidation
    const badResult = await processRealtimeNotificationMessage(
      '{bad',
      'user-1',
      () => true,
      dedup,
      invalidator,
    )
    assert.equal(badResult, false)
    assert.deepEqual(invalidated, [])

    // Valid message -> invalidates user-1 list & unread-count
    const validResult = await processRealtimeNotificationMessage(
      makeNotificationJson(),
      'user-1',
      () => true,
      dedup,
      invalidator,
    )
    assert.equal(validResult, true)
    assert.deepEqual(invalidated, [
      ['notifications', 'user-1', 'list'],
      ['notifications', 'user-1', 'unread-count'],
    ])

    // Duplicate delivery -> ignored
    const dupResult = await processRealtimeNotificationMessage(
      makeNotificationJson(),
      'user-1',
      () => true,
      dedup,
      invalidator,
    )
    assert.equal(dupResult, false)
    assert.equal(invalidated.length, 2)
  })

  it('blocks stale callbacks after logout or session replacement', async () => {
    const dedup = new EventDeduplicator()
    const invalidated: Array<readonly unknown[]> = []
    const invalidator = {
      invalidateQueries: ({ queryKey }: { queryKey: readonly unknown[] }) => {
        invalidated.push(queryKey)
      },
    }

    let currentSessionUser: string | null = 'user-1'
    const isUser1Active = () => currentSessionUser === 'user-1'

    // Simulate logout or switch to user-2 before callback executes
    currentSessionUser = 'user-2'

    const processed = await processRealtimeNotificationMessage(
      makeNotificationJson(),
      'user-1',
      isUser1Active,
      dedup,
      invalidator,
    )
    assert.equal(processed, false)
    assert.deepEqual(invalidated, [])
  })

  it('subscribes once to /user/queue/notifications, restores on reconnect, and cleans up on logout', async () => {
    let client: MockNotificationStompClient | null = null
    const manager = new WebSocketManager({
      brokerURL: 'ws://localhost:5173/ws',
      getAccessToken: () => 'token-1',
      getSessionEpoch: () => 1,
      refreshSession: async () => makeAuthResponse(),
      createClient: (config) => {
        client = new MockNotificationStompClient(config)
        return client
      },
    })

    const dedup = new EventDeduplicator()
    const invalidated: Array<readonly unknown[]> = []
    const invalidator = {
      invalidateQueries: ({ queryKey }: { queryKey: readonly unknown[] }) => {
        invalidated.push(queryKey)
      },
    }

    manager.connect()
    await client!.simulateConnect()

    const unsub = manager.subscribe(USER_NOTIFICATIONS_DESTINATION, (msg) => {
      void processRealtimeNotificationMessage(
        msg.body,
        'user-1',
        () => true,
        dedup,
        invalidator,
      )
    })

    assert.deepEqual(client!.subscribedDestinations, [USER_NOTIFICATIONS_DESTINATION])
    assert.equal(manager.getActiveSubscriptionCount(), 1)

    client!.simulateMessage(USER_NOTIFICATIONS_DESTINATION, makeNotificationJson())
    await Promise.resolve()
    assert.equal(invalidated.length, 2)

    // Reconnect restores subscription once
    client!.simulateClose()
    assert.equal(manager.getActiveSubscriptionCount(), 0)
    await client!.simulateConnect()
    assert.equal(manager.getActiveSubscriptionCount(), 1)
    assert.deepEqual(client!.subscribedDestinations, [
      USER_NOTIFICATIONS_DESTINATION,
      USER_NOTIFICATIONS_DESTINATION,
    ])

    // Logout / unsubscribe cleans up
    unsub()
    await manager.deactivate()
    dedup.clear()
    assert.equal(manager.getActiveSubscriptionCount(), 0)
    assert.equal(manager.getDesiredSubscriptionCount(), 0)
    assert.equal(dedup.size(), 0)
  })
})
