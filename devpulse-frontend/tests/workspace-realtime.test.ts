import assert from 'node:assert/strict'
import { describe, it } from 'node:test'
import type { IFrame, IMessage, StompConfig, StompSubscription } from '@stomp/stompjs'
import { WebSocketManager, type StompClientLike, type StompMessageHandler } from '../src/api/websocket-manager.ts'
import { EventDeduplicator } from '../src/features/realtime/lib/event-deduplicator.ts'
import {
  parseWorkspaceEventMessage,
  type WorkspaceEventEnvelope,
} from '../src/features/realtime/lib/workspace-event-contract.ts'
import {
  routeWorkspaceEvent,
  type QueryInvalidator,
} from '../src/features/realtime/lib/workspace-event-router.ts'
import type { AuthResponse } from '../src/types/auth.ts'

const WS_ID = '11111111-1111-1111-1111-111111111111'
const OTHER_WS_ID = '22222222-2222-2222-2222-222222222222'
const PROJ_ID = '33333333-3333-3333-3333-333333333333'
const ISSUE_ID = '44444444-4444-4444-4444-444444444444'
const COMMENT_ID = '55555555-5555-5555-5555-555555555555'
const EVT_ID = '66666666-6666-6666-6666-666666666666'
const SPRINT_ID = '77777777-7777-7777-7777-777777777777'

function makeEnvelope(
  eventType: string,
  payload: Record<string, unknown>,
  overrides: Partial<WorkspaceEventEnvelope> = {},
): WorkspaceEventEnvelope {
  return {
    eventId: EVT_ID,
    eventType,
    eventVersion: 1,
    aggregateType: 'issue',
    aggregateId: ISSUE_ID,
    workspaceId: WS_ID,
    occurredAt: '2026-12-07T10:00:00Z',
    payload,
    ...overrides,
  }
}

function makeInvalidatorRecorder() {
  const invalidatedKeys: Array<readonly unknown[]> = []
  const invalidator: QueryInvalidator = {
    invalidateQueries: ({ queryKey }) => {
      invalidatedKeys.push(queryKey)
    },
  }
  return { invalidator, invalidatedKeys }
}

class MockRealtimeStompClient implements StompClientLike {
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

describe('workspace event envelope validation (Phase 16.7C)', () => {
  it('parses a valid workspace event matching expectedWorkspaceId', () => {
    const raw = JSON.stringify(makeEnvelope('ISSUE_CREATED', { projectId: PROJ_ID, issueId: ISSUE_ID }))
    const parsed = parseWorkspaceEventMessage(raw, WS_ID)
    assert.ok(parsed)
    assert.equal(parsed.eventId, EVT_ID)
    assert.equal(parsed.eventType, 'ISSUE_CREATED')
    assert.equal(parsed.workspaceId, WS_ID)
  })

  it('rejects missing eventId, missing/mismatched workspaceId, invalid payload, and malformed JSON', () => {
    assert.equal(parseWorkspaceEventMessage('{bad json', WS_ID), null)
    assert.equal(parseWorkspaceEventMessage('null', WS_ID), null)
    assert.equal(
      parseWorkspaceEventMessage(
        JSON.stringify({ ...makeEnvelope('ISSUE_CREATED', {}), eventId: '' }),
        WS_ID,
      ),
      null,
    )
    assert.equal(
      parseWorkspaceEventMessage(
        JSON.stringify({ ...makeEnvelope('ISSUE_CREATED', {}), workspaceId: '' }),
        WS_ID,
      ),
      null,
    )
    assert.equal(
      parseWorkspaceEventMessage(
        JSON.stringify({ ...makeEnvelope('ISSUE_CREATED', {}), workspaceId: OTHER_WS_ID }),
        WS_ID,
      ),
      null,
    )
    assert.equal(
      parseWorkspaceEventMessage(
        JSON.stringify({ ...makeEnvelope('ISSUE_CREATED', {}), payload: null }),
        WS_ID,
      ),
      null,
    )
    assert.equal(
      parseWorkspaceEventMessage(
        JSON.stringify({ ...makeEnvelope('ISSUE_CREATED', {}), payload: ['bad'] }),
        WS_ID,
      ),
      null,
    )
  })

  it('allows unknown eventType through parser so router can safely ignore it', () => {
    const raw = JSON.stringify(makeEnvelope('FUTURE_EVENT_TYPE', { foo: 'bar' }))
    const parsed = parseWorkspaceEventMessage(raw, WS_ID)
    assert.ok(parsed)
    assert.equal(parsed.eventType, 'FUTURE_EVENT_TYPE')
  })

  it('accepts valid backend-shaped events with empty payload or fractional ISO timestamps', () => {
    const raw = JSON.stringify(
      makeEnvelope('WORKSPACE_UPDATED', {}, { occurredAt: '2026-12-07T10:00:00.123456Z' }),
    )
    const parsed = parseWorkspaceEventMessage(raw, WS_ID)
    assert.ok(parsed)
    assert.equal(parsed.eventVersion, 1)
    assert.equal(parsed.aggregateType, 'issue')
    assert.equal(parsed.aggregateId, ISSUE_ID)
    assert.equal(parsed.occurredAt, '2026-12-07T10:00:00.123456Z')
  })

  it('rejects missing or invalid eventVersion, aggregateType, aggregateId, and occurredAt', () => {
    const base = makeEnvelope('ISSUE_CREATED', {})

    // Missing eventVersion
    const withoutVersion = { ...base } as Record<string, unknown>
    delete withoutVersion.eventVersion
    assert.equal(parseWorkspaceEventMessage(JSON.stringify(withoutVersion), WS_ID), null)

    // Invalid / unsupported eventVersion
    for (const badVersion of [0, 2, -1, 1.5, '1', null]) {
      assert.equal(
        parseWorkspaceEventMessage(JSON.stringify({ ...base, eventVersion: badVersion }), WS_ID),
        null,
      )
    }

    // Missing / blank aggregateType
    const withoutAggType = { ...base } as Record<string, unknown>
    delete withoutAggType.aggregateType
    assert.equal(parseWorkspaceEventMessage(JSON.stringify(withoutAggType), WS_ID), null)
    assert.equal(
      parseWorkspaceEventMessage(JSON.stringify({ ...base, aggregateType: '   ' }), WS_ID),
      null,
    )

    // Missing / invalid aggregateId
    const withoutAggId = { ...base } as Record<string, unknown>
    delete withoutAggId.aggregateId
    assert.equal(parseWorkspaceEventMessage(JSON.stringify(withoutAggId), WS_ID), null)
    assert.equal(
      parseWorkspaceEventMessage(JSON.stringify({ ...base, aggregateId: 'not-a-uuid' }), WS_ID),
      null,
    )

    // Missing / invalid occurredAt
    const withoutOccurredAt = { ...base } as Record<string, unknown>
    delete withoutOccurredAt.occurredAt
    assert.equal(parseWorkspaceEventMessage(JSON.stringify(withoutOccurredAt), WS_ID), null)
    for (const badTs of ['', 'not-a-date', '2026-12-07', '2026-13-45T99:99:99Z', 123456]) {
      assert.equal(
        parseWorkspaceEventMessage(JSON.stringify({ ...base, occurredAt: badTs }), WS_ID),
        null,
      )
    }
  })

  it('rejects invalid envelopes before they enter the deduplicator', () => {
    const dedup = new EventDeduplicator()
    const invalidRaw = JSON.stringify({ ...makeEnvelope('ISSUE_CREATED', {}), eventVersion: 99 })
    const parsed = parseWorkspaceEventMessage(invalidRaw, WS_ID)
    assert.equal(parsed, null)
    assert.equal(dedup.size(), 0)
  })
})

describe('EventDeduplicator (Phase 16.7C)', () => {
  it('accepts first event, ignores duplicates, evicts oldest at capacity, and clears on reset', () => {
    const dedup = new EventDeduplicator(3)

    assert.equal(dedup.shouldProcess('evt-1'), true)
    assert.equal(dedup.shouldProcess('evt-1'), false)
    assert.equal(dedup.shouldProcess('evt-2'), true)
    assert.equal(dedup.shouldProcess('evt-3'), true)
    assert.equal(dedup.size(), 3)

    // Adding evt-4 evicts evt-1
    assert.equal(dedup.shouldProcess('evt-4'), true)
    assert.equal(dedup.size(), 3)
    assert.equal(dedup.shouldProcess('evt-1'), true)

    // Session reset clears state
    dedup.clear()
    assert.equal(dedup.size(), 0)
    assert.equal(dedup.shouldProcess('evt-4'), true)
  })
})

describe('workspace event invalidation router (Phase 16.7C)', () => {
  it('routes workspace events to workspace list and detail keys', async () => {
    for (const eventType of ['WORKSPACE_CREATED', 'WORKSPACE_UPDATED', 'WORKSPACE_DELETED']) {
      const { invalidator, invalidatedKeys } = makeInvalidatorRecorder()
      await routeWorkspaceEvent(makeEnvelope(eventType, { workspaceId: WS_ID }), invalidator)
      assert.deepEqual(invalidatedKeys, [
        ['workspaces'],
        ['workspaces', WS_ID],
      ])
    }
  })

  it('routes project events to project list and detail keys', async () => {
    for (const eventType of [
      'PROJECT_CREATED',
      'PROJECT_UPDATED',
      'PROJECT_STATUS_CHANGED',
      'PROJECT_DELETED',
    ]) {
      const { invalidator, invalidatedKeys } = makeInvalidatorRecorder()
      await routeWorkspaceEvent(
        makeEnvelope(eventType, { workspaceId: WS_ID, projectId: PROJ_ID }),
        invalidator,
      )
      assert.deepEqual(invalidatedKeys, [
        ['workspaces', WS_ID, 'projects'],
        ['workspaces', WS_ID, 'projects', 'detail', PROJ_ID],
      ])
    }
  })

  it('routes issue creation/deletion and issue update/status/priority/assignee events', async () => {
    for (const eventType of ['ISSUE_CREATED', 'ISSUE_DELETED']) {
      const { invalidator, invalidatedKeys } = makeInvalidatorRecorder()
      await routeWorkspaceEvent(
        makeEnvelope(eventType, { workspaceId: WS_ID, projectId: PROJ_ID, issueId: ISSUE_ID }),
        invalidator,
      )
      assert.deepEqual(invalidatedKeys, [
        ['workspaces', WS_ID, 'projects', PROJ_ID, 'issues', 'list'],
      ])
    }

    for (const eventType of [
      'ISSUE_UPDATED',
      'ISSUE_PRIORITY_CHANGED',
      'ISSUE_ASSIGNEE_CHANGED',
      'ISSUE_STATUS_CHANGED',
    ]) {
      const { invalidator, invalidatedKeys } = makeInvalidatorRecorder()
      await routeWorkspaceEvent(
        makeEnvelope(eventType, { workspaceId: WS_ID, projectId: PROJ_ID, issueId: ISSUE_ID }),
        invalidator,
      )
      assert.deepEqual(invalidatedKeys, [
        ['workspaces', WS_ID, 'projects', PROJ_ID, 'issues', 'list'],
        ['workspaces', WS_ID, 'projects', PROJ_ID, 'issues', 'detail', ISSUE_ID],
        ['workspaces', WS_ID, 'projects', PROJ_ID, 'issues', ISSUE_ID, 'activities'],
      ])
    }

    const { invalidator, invalidatedKeys } = makeInvalidatorRecorder()
    await routeWorkspaceEvent(
      makeEnvelope('GITHUB_ISSUE_REFERENCED', {
        workspaceId: WS_ID,
        projectId: PROJ_ID,
        issueId: ISSUE_ID,
      }),
      invalidator,
    )
    assert.deepEqual(invalidatedKeys, [
      ['workspaces', WS_ID, 'projects', PROJ_ID, 'issues', 'list'],
      ['workspaces', WS_ID, 'projects', PROJ_ID, 'issues', 'detail', ISSUE_ID],
      ['workspaces', WS_ID, 'projects', PROJ_ID, 'issues', ISSUE_ID, 'activities'],
      ['workspaces', WS_ID, 'projects', PROJ_ID, 'issues', ISSUE_ID, 'github-references'],
    ])
  })

  it('routes comment events using payload.issueId (not comment aggregateId)', async () => {
    for (const eventType of [
      'ISSUE_COMMENT_CREATED',
      'ISSUE_COMMENT_UPDATED',
      'ISSUE_COMMENT_DELETED',
    ]) {
      const { invalidator, invalidatedKeys } = makeInvalidatorRecorder()
      await routeWorkspaceEvent(
        makeEnvelope(
          eventType,
          { commentId: COMMENT_ID, issueId: ISSUE_ID, projectId: PROJ_ID, workspaceId: WS_ID },
          { aggregateType: 'issue_comment', aggregateId: COMMENT_ID },
        ),
        invalidator,
      )
      assert.deepEqual(invalidatedKeys, [
        ['workspaces', WS_ID, 'projects', PROJ_ID, 'issues', ISSUE_ID, 'comments'],
        ['workspaces', WS_ID, 'projects', PROJ_ID, 'issues', ISSUE_ID, 'activities'],
      ])
    }
  })

  it('routes attachment and sprint-issue events safely', async () => {
    for (const eventType of ['ISSUE_ATTACHMENT_ADDED', 'ISSUE_ATTACHMENT_DELETED']) {
      const { invalidator, invalidatedKeys } = makeInvalidatorRecorder()
      await routeWorkspaceEvent(
        makeEnvelope(eventType, { workspaceId: WS_ID, projectId: PROJ_ID, issueId: ISSUE_ID }),
        invalidator,
      )
      assert.deepEqual(invalidatedKeys, [
        ['workspaces', WS_ID, 'projects', PROJ_ID, 'issues', ISSUE_ID, 'activities'],
      ])
    }

    for (const eventType of ['SPRINT_ISSUE_ASSIGNED', 'SPRINT_ISSUE_REMOVED']) {
      const { invalidator, invalidatedKeys } = makeInvalidatorRecorder()
      await routeWorkspaceEvent(
        makeEnvelope(eventType, {
          workspaceId: WS_ID,
          projectId: PROJ_ID,
          sprintId: SPRINT_ID,
          issueId: ISSUE_ID,
        }),
        invalidator,
      )
      assert.deepEqual(invalidatedKeys, [
        ['workspaces', WS_ID, 'projects', PROJ_ID, 'sprints', 'list'],
        ['workspaces', WS_ID, 'projects', PROJ_ID, 'sprints', 'assigned-issue-ids'],
        ['workspaces', WS_ID, 'projects', PROJ_ID, 'sprints', 'detail', SPRINT_ID],
        ['workspaces', WS_ID, 'projects', PROJ_ID, 'sprints', SPRINT_ID, 'issues'],
        ['workspaces', WS_ID, 'projects', PROJ_ID, 'issues', 'detail', ISSUE_ID],
        ['workspaces', WS_ID, 'projects', PROJ_ID, 'issues', ISSUE_ID, 'activities'],
      ])
    }
  })

  it('routes all five sprint lifecycle events to sprint list, assigned-issue-ids, and detail keys', async () => {
    for (const eventType of [
      'SPRINT_CREATED',
      'SPRINT_UPDATED',
      'SPRINT_STARTED',
      'SPRINT_COMPLETED',
      'SPRINT_DELETED',
    ]) {
      const { invalidator, invalidatedKeys } = makeInvalidatorRecorder()
      await routeWorkspaceEvent(
        makeEnvelope(eventType, {
          workspaceId: WS_ID,
          projectId: PROJ_ID,
          sprintId: SPRINT_ID,
        }),
        invalidator,
      )
      assert.deepEqual(invalidatedKeys, [
        ['workspaces', WS_ID, 'projects', PROJ_ID, 'sprints', 'list'],
        ['workspaces', WS_ID, 'projects', PROJ_ID, 'sprints', 'assigned-issue-ids'],
        ['workspaces', WS_ID, 'projects', PROJ_ID, 'sprints', 'detail', SPRINT_ID],
      ])
    }

    // Without sprintId, invalidates project sprint lists and assigned-issue-ids without guessing detail
    const { invalidator, invalidatedKeys } = makeInvalidatorRecorder()
    await routeWorkspaceEvent(
      makeEnvelope('SPRINT_CREATED', { workspaceId: WS_ID, projectId: PROJ_ID }),
      invalidator,
    )
    assert.deepEqual(invalidatedKeys, [
      ['workspaces', WS_ID, 'projects', PROJ_ID, 'sprints', 'list'],
      ['workspaces', WS_ID, 'projects', PROJ_ID, 'sprints', 'assigned-issue-ids'],
    ])
  })

  it('routes GITHUB_REPOSITORY_CONNECTED and GITHUB_REPOSITORY_DISCONNECTED to project GitHub and webhook-health keys', async () => {
    const { invalidator, invalidatedKeys } = makeInvalidatorRecorder()

    await routeWorkspaceEvent(
      makeEnvelope('GITHUB_REPOSITORY_CONNECTED', { projectId: PROJ_ID }, { aggregateType: 'github_repository' }),
      invalidator,
    )
    await routeWorkspaceEvent(
      makeEnvelope('GITHUB_REPOSITORY_DISCONNECTED', { projectId: PROJ_ID }, { aggregateType: 'github_repository' }),
      invalidator,
    )

    assert.deepEqual(invalidatedKeys, [
      ['workspaces', WS_ID, 'projects', PROJ_ID, 'github', 'repository'],
      ['workspaces', WS_ID, 'projects', PROJ_ID, 'github', 'webhook-health'],
      ['workspaces', WS_ID, 'projects', PROJ_ID, 'github', 'repository'],
      ['workspaces', WS_ID, 'projects', PROJ_ID, 'github', 'webhook-health'],
    ])
  })

  it('routes GITHUB_APP_REPOSITORY_ACCESS_REVOKED and GITHUB_APP_REPOSITORY_RESTORED to project GitHub and webhook-health keys', async () => {
    const { invalidator, invalidatedKeys } = makeInvalidatorRecorder()

    await routeWorkspaceEvent(
      makeEnvelope('GITHUB_APP_REPOSITORY_ACCESS_REVOKED', { projectId: PROJ_ID }, { aggregateType: 'github_repository' }),
      invalidator,
    )
    await routeWorkspaceEvent(
      makeEnvelope('GITHUB_APP_REPOSITORY_RESTORED', { projectId: PROJ_ID }, { aggregateType: 'github_repository' }),
      invalidator,
    )

    assert.deepEqual(invalidatedKeys, [
      ['workspaces', WS_ID, 'projects', PROJ_ID, 'github', 'repository'],
      ['workspaces', WS_ID, 'projects', PROJ_ID, 'github', 'webhook-health'],
      ['workspaces', WS_ID, 'projects', PROJ_ID, 'github', 'repository'],
      ['workspaces', WS_ID, 'projects', PROJ_ID, 'github', 'webhook-health'],
    ])
  })

  it('routes GITHUB_APP_INSTALLATION_* lifecycle events to workspace projects query key', async () => {
    const { invalidator, invalidatedKeys } = makeInvalidatorRecorder()

    await routeWorkspaceEvent(
      makeEnvelope('GITHUB_APP_INSTALLATION_SUSPENDED', {}, { aggregateType: 'github_installation' }),
      invalidator,
    )
    await routeWorkspaceEvent(
      makeEnvelope('GITHUB_APP_INSTALLATION_REACTIVATED', {}, { aggregateType: 'github_installation' }),
      invalidator,
    )
    await routeWorkspaceEvent(
      makeEnvelope('GITHUB_APP_INSTALLATION_DELETED', {}, { aggregateType: 'github_installation' }),
      invalidator,
    )

    assert.deepEqual(invalidatedKeys, [
      ['workspaces', WS_ID, 'projects'],
      ['workspaces', WS_ID, 'projects'],
      ['workspaces', WS_ID, 'projects'],
    ])
  })

  it('ignores GITHUB_REPOSITORY_* events with missing/invalid projectId or mismatched workspace', async () => {
    const { invalidator, invalidatedKeys } = makeInvalidatorRecorder()

    await routeWorkspaceEvent(makeEnvelope('GITHUB_REPOSITORY_CONNECTED', {}), invalidator)
    await routeWorkspaceEvent(
      makeEnvelope('GITHUB_REPOSITORY_DISCONNECTED', { projectId: 'not-a-uuid' }),
      invalidator,
    )
    assert.deepEqual(invalidatedKeys, [])

    const wrongWorkspaceRaw = JSON.stringify(
      makeEnvelope('GITHUB_REPOSITORY_CONNECTED', { projectId: PROJ_ID }, { workspaceId: OTHER_WS_ID }),
    )
    assert.equal(parseWorkspaceEventMessage(wrongWorkspaceRaw, WS_ID), null)
  })

  it('ignores missing projectId/issueId and unknown event types', async () => {
    const { invalidator, invalidatedKeys } = makeInvalidatorRecorder()

    await routeWorkspaceEvent(makeEnvelope('ISSUE_CREATED', {}), invalidator)
    await routeWorkspaceEvent(makeEnvelope('ISSUE_COMMENT_CREATED', { projectId: PROJ_ID }), invalidator)
    await routeWorkspaceEvent(makeEnvelope('SPRINT_CREATED', {}), invalidator)
    await routeWorkspaceEvent(makeEnvelope('UNKNOWN_EVENT', { projectId: PROJ_ID }), invalidator)

    assert.deepEqual(invalidatedKeys, [])
  })
})

describe('workspace subscription lifecycle with WebSocketManager (Phase 16.7C)', () => {
  it('subscribes to active workspace, switches cleanly, restores on reconnect, deduplicates, and cleans up on logout', async () => {
    let client: MockRealtimeStompClient | null = null
    const manager = new WebSocketManager({
      brokerURL: 'ws://localhost:5173/ws',
      getAccessToken: () => 'token-1',
      getSessionEpoch: () => 1,
      refreshSession: async () => makeAuthResponse(),
      createClient: (config) => {
        client = new MockRealtimeStompClient(config)
        return client
      },
    })

    const dedup = new EventDeduplicator()
    const { invalidator, invalidatedKeys } = makeInvalidatorRecorder()

    manager.connect()
    await client!.simulateConnect()

    const destWs1 = `/topic/workspaces/${WS_ID}/events`
    const unsubWs1 = manager.subscribe(destWs1, (msg) => {
      const env = parseWorkspaceEventMessage(msg.body, WS_ID)
      if (env && dedup.shouldProcess(env.eventId)) {
        void routeWorkspaceEvent(env, invalidator)
      }
    })
    assert.deepEqual(client!.subscribedDestinations, [destWs1])

    // Switch workspace: unsubscribe WS_ID, subscribe OTHER_WS_ID
    unsubWs1()
    const destWs2 = `/topic/workspaces/${OTHER_WS_ID}/events`
    manager.subscribe(destWs2, (msg) => {
      const env = parseWorkspaceEventMessage(msg.body, OTHER_WS_ID)
      if (env && dedup.shouldProcess(env.eventId)) {
        void routeWorkspaceEvent(env, invalidator)
      }
    })
    assert.deepEqual(client!.unsubscribedDestinations, [destWs1])
    assert.deepEqual(client!.subscribedDestinations, [destWs1, destWs2])
    assert.equal(manager.getActiveSubscriptionCount(), 1)

    // Deliver an event, then simulate reconnect and duplicate redelivery
    const eventJson = JSON.stringify(
      makeEnvelope('ISSUE_CREATED', { projectId: PROJ_ID }, { workspaceId: OTHER_WS_ID }),
    )
    client!.simulateMessage(destWs2, eventJson)
    assert.equal(invalidatedKeys.length, 1)

    client!.simulateClose()
    assert.equal(manager.getActiveSubscriptionCount(), 0)

    await client!.simulateConnect()
    assert.equal(manager.getActiveSubscriptionCount(), 1)
    assert.deepEqual(client!.subscribedDestinations, [destWs1, destWs2, destWs2])

    // Duplicate delivery after reconnect is ignored
    client!.simulateMessage(destWs2, eventJson)
    assert.equal(invalidatedKeys.length, 1)

    // Logout cleanup
    await manager.deactivate()
    dedup.clear()
    assert.equal(manager.getActiveSubscriptionCount(), 0)
    assert.equal(manager.getDesiredSubscriptionCount(), 0)
    assert.equal(dedup.size(), 0)
  })
})
