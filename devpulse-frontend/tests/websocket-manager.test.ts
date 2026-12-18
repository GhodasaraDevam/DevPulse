import assert from 'node:assert/strict'
import { describe, it } from 'node:test'
import type { IFrame, IMessage, StompConfig, StompSubscription } from '@stomp/stompjs'
import {
  resolveWebSocketBrokerUrl,
  WebSocketManager,
  type StompClientLike,
  type StompMessageHandler,
} from '../src/api/websocket-manager.ts'
import type { AuthResponse } from '../src/types/auth.ts'

class MockStompClient implements StompClientLike {
  active = false
  connected = false
  connectHeaders: Record<string, string> = {}
  beforeConnect?: StompConfig['beforeConnect']
  onConnect?: StompConfig['onConnect']
  onDisconnect?: StompConfig['onDisconnect']
  onStompError?: StompConfig['onStompError']
  onWebSocketClose?: StompConfig['onWebSocketClose']
  onWebSocketError?: StompConfig['onWebSocketError']

  activateCount = 0
  deactivateCount = 0
  subscribedDestinations: string[] = []
  unsubscribedDestinations: string[] = []
  private readonly handlersByDestination = new Map<string, StompMessageHandler>()
  private pendingDeactivateResolve: (() => void) | null = null
  deferDeactivate = false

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
    this.activateCount += 1
  }

  async deactivate(): Promise<void> {
    this.active = false
    this.connected = false
    this.deactivateCount += 1
    if (this.deferDeactivate) {
      await new Promise<void>((resolve) => {
        this.pendingDeactivateResolve = resolve
      })
    }
  }

  finishDeferredDeactivate(): void {
    this.pendingDeactivateResolve?.()
    this.pendingDeactivateResolve = null
  }

  subscribe(destination: string, callback: StompMessageHandler): StompSubscription {
    this.subscribedDestinations.push(destination)
    this.handlersByDestination.set(destination, callback)
    return {
      id: `sub-${destination}`,
      unsubscribe: () => {
        this.unsubscribedDestinations.push(destination)
        this.handlersByDestination.delete(destination)
      },
    }
  }

  simulateMessage(destination: string, body: string): void {
    const handler = this.handlersByDestination.get(destination)
    handler?.({ body, headers: {} } as unknown as IMessage)
  }

  async simulateConnect(): Promise<void> {
    if (this.beforeConnect) {
      await this.beforeConnect(this as never)
    }
    if (!this.active) return
    this.connected = true
    this.onConnect?.({} as IFrame)
  }

  simulateDisconnect(): void {
    this.connected = false
    this.onDisconnect?.({} as IFrame)
  }

  simulateStompError(message: string): void {
    this.onStompError?.({
      headers: { message },
      body: '',
    } as unknown as IFrame)
  }

  simulateWebSocketError(): void {
    this.onWebSocketError?.({} as Event)
  }

  simulateWebSocketClose(): void {
    this.connected = false
    this.onWebSocketClose?.({} as CloseEvent)
  }
}

function makeAuthResponse(accessToken: string): AuthResponse {
  return {
    accessToken,
    tokenType: 'Bearer',
    expiresIn: 900,
    user: {
      id: 'user-1',
      email: 'alice@devpulse.local',
      fullName: 'Alice Johnson',
      createdAt: '2026-12-06T00:00:00Z',
    },
  }
}

function createDeferred<T>() {
  let resolve!: (value: T) => void
  let reject!: (reason?: unknown) => void
  const promise = new Promise<T>((res, rej) => {
    resolve = res
    reject = rej
  })
  return { promise, resolve, reject }
}

describe('WebSocketManager (Phase 16.7B + 16.7B3)', () => {
  it('retrieves the latest access token at connect time and on reconnect', async () => {
    let token: string | null = 'initial-token'
    let createdClient: MockStompClient | null = null

    const manager = new WebSocketManager({
      brokerURL: 'ws://localhost:5173/ws',
      getAccessToken: () => token,
      getSessionEpoch: () => 1,
      refreshSession: async () => makeAuthResponse('unused'),
      createClient: (config) => {
        createdClient = new MockStompClient(config)
        return createdClient
      },
    })

    token = 'fresh-token-1'
    manager.connect()
    assert.ok(createdClient)
    await createdClient!.simulateConnect()

    assert.equal(createdClient!.connectHeaders.Authorization, 'Bearer fresh-token-1')
    assert.equal(manager.getStatus().state, 'connected')

    createdClient!.simulateWebSocketClose()
    assert.equal(manager.getStatus().state, 'reconnecting')

    token = 'fresh-token-2'
    await createdClient!.simulateConnect()
    assert.equal(createdClient!.connectHeaders.Authorization, 'Bearer fresh-token-2')
    assert.equal(manager.getStatus().state, 'connected')
  })

  it('refreshes session once on STOMP auth error and reconnects with new token', async () => {
    let token: string | null = 'expired-token'
    let refreshCalls = 0
    let createdClient: MockStompClient | null = null
    const refreshDeferred = createDeferred<AuthResponse>()

    const manager = new WebSocketManager({
      brokerURL: 'ws://localhost:5173/ws',
      getAccessToken: () => token,
      getSessionEpoch: () => 1,
      refreshSession: async () => {
        refreshCalls += 1
        return refreshDeferred.promise
      },
      createClient: (config) => {
        createdClient = new MockStompClient(config)
        return createdClient
      },
    })

    manager.connect()
    await createdClient!.simulateConnect()

    createdClient!.simulateStompError('Invalid authentication token')
    assert.equal(refreshCalls, 1)
    assert.equal(manager.getStatus().state, 'reconnecting')

    token = 'refreshed-token'
    refreshDeferred.resolve(makeAuthResponse('refreshed-token'))
    await Promise.resolve()
    await Promise.resolve()

    await createdClient!.simulateConnect()
    assert.equal(createdClient!.connectHeaders.Authorization, 'Bearer refreshed-token')
    assert.equal(manager.getStatus().state, 'connected')
  })

  it('stops reconnection and enters auth error state when refresh fails', async () => {
    let refreshCalls = 0
    let createdClient: MockStompClient | null = null
    const refreshDeferred = createDeferred<AuthResponse>()

    const manager = new WebSocketManager({
      brokerURL: 'ws://localhost:5173/ws',
      getAccessToken: () => 'expired-token',
      getSessionEpoch: () => 1,
      refreshSession: async () => {
        refreshCalls += 1
        return refreshDeferred.promise
      },
      createClient: (config) => {
        createdClient = new MockStompClient(config)
        return createdClient
      },
    })

    manager.connect()
    await createdClient!.simulateConnect()

    createdClient!.simulateStompError('Authentication required')
    refreshDeferred.reject(new Error('Refresh failed'))
    await new Promise((resolve) => setTimeout(resolve, 0))

    assert.equal(refreshCalls, 1)
    assert.equal(createdClient!.active, false)
    assert.equal(manager.getStatus().state, 'error')
    assert.equal(manager.getStatus().errorKind, 'auth')
  })

  it('does not trigger refresh on network WebSocket errors', async () => {
    let refreshCalls = 0
    let createdClient: MockStompClient | null = null

    const manager = new WebSocketManager({
      brokerURL: 'ws://localhost:5173/ws',
      getAccessToken: () => 'valid-token',
      getSessionEpoch: () => 1,
      refreshSession: async () => {
        refreshCalls += 1
        return makeAuthResponse('should-not-happen')
      },
      createClient: (config) => {
        createdClient = new MockStompClient(config)
        return createdClient
      },
    })

    manager.connect()
    createdClient!.simulateWebSocketError()

    assert.equal(refreshCalls, 0)
    assert.equal(manager.getStatus().state, 'reconnecting')
    assert.equal(manager.getStatus().errorKind, 'network')
  })

  it('prevents duplicate client creation/activation and cleans up on deactivate (logout)', async () => {
    let clientCount = 0
    let createdClient: MockStompClient | null = null

    const manager = new WebSocketManager({
      brokerURL: 'ws://localhost:5173/ws',
      getAccessToken: () => 'valid-token',
      getSessionEpoch: () => 1,
      refreshSession: async () => makeAuthResponse('valid-token'),
      createClient: (config) => {
        clientCount += 1
        createdClient = new MockStompClient(config)
        return createdClient
      },
    })

    manager.connect()
    manager.connect()
    assert.equal(clientCount, 1)
    assert.equal(createdClient!.activateCount, 1)

    await createdClient!.simulateConnect()
    manager.subscribe('/topic/workspaces/ws-1/events', () => {})
    assert.equal(manager.getActiveSubscriptionCount(), 1)

    await manager.deactivate()
    assert.equal(createdClient!.deactivateCount, 1)
    assert.equal(createdClient!.unsubscribedDestinations.length, 1)
    assert.equal(manager.getActiveSubscriptionCount(), 0)
    assert.equal(manager.getDesiredSubscriptionCount(), 0)
    assert.equal(manager.getStatus().state, 'disconnected')
  })

  it('aborts stale session callbacks when sessionEpoch changes during connect', async () => {
    let epoch = 1
    let createdClient: MockStompClient | null = null

    const manager = new WebSocketManager({
      brokerURL: 'ws://localhost:5173/ws',
      getAccessToken: () => 'token-epoch-1',
      getSessionEpoch: () => epoch,
      refreshSession: async () => makeAuthResponse('token-epoch-1'),
      createClient: (config) => {
        createdClient = new MockStompClient(config)
        return createdClient
      },
    })

    manager.connect()
    epoch = 2
    await createdClient!.simulateConnect()

    assert.equal(createdClient!.active, false)
    assert.equal(manager.getStatus().state, 'disconnected')
  })

  // Phase 16.7B3 Regression Tests

  it('1. ignores old client delayed onWebSocketClose after deactivate() and new connect()', async () => {
    const clients: MockStompClient[] = []
    const manager = new WebSocketManager({
      brokerURL: 'ws://localhost:5173/ws',
      getAccessToken: () => 'valid-token',
      getSessionEpoch: () => 1,
      refreshSession: async () => makeAuthResponse('valid-token'),
      createClient: (config) => {
        const c = new MockStompClient(config)
        clients.push(c)
        return c
      },
    })

    manager.connect()
    const oldClient = clients[0]!
    oldClient.deferDeactivate = true
    await oldClient.simulateConnect()

    const deactivatePromise = manager.deactivate()
    manager.connect()
    const newClient = clients[1]!
    await newClient.simulateConnect()
    manager.subscribe('/topic/workspaces/ws-1/events', () => {})

    // Delayed close from old client fires while new client is connected
    oldClient.simulateWebSocketClose()
    oldClient.finishDeferredDeactivate()
    await deactivatePromise

    assert.equal(manager.getStatus().state, 'connected')
    assert.equal(manager.getActiveSubscriptionCount(), 1)
  })

  it('2. ignores old client delayed onDisconnect without overwriting new connection state', async () => {
    const clients: MockStompClient[] = []
    const manager = new WebSocketManager({
      brokerURL: 'ws://localhost:5173/ws',
      getAccessToken: () => 'valid-token',
      getSessionEpoch: () => 1,
      refreshSession: async () => makeAuthResponse('valid-token'),
      createClient: (config) => {
        const c = new MockStompClient(config)
        clients.push(c)
        return c
      },
    })

    manager.connect()
    const oldClient = clients[0]!
    oldClient.deferDeactivate = true
    await oldClient.simulateConnect()

    const deactivatePromise = manager.deactivate()
    manager.connect()
    const newClient = clients[1]!
    await newClient.simulateConnect()

    oldClient.simulateDisconnect()
    oldClient.finishDeferredDeactivate()
    await deactivatePromise

    assert.equal(manager.getStatus().state, 'connected')
  })

  it('3. ignores old client delayed onStompError without triggering refresh for new session', async () => {
    const clients: MockStompClient[] = []
    let refreshCalls = 0
    const manager = new WebSocketManager({
      brokerURL: 'ws://localhost:5173/ws',
      getAccessToken: () => 'valid-token',
      getSessionEpoch: () => 1,
      refreshSession: async () => {
        refreshCalls += 1
        return makeAuthResponse('unused')
      },
      createClient: (config) => {
        const c = new MockStompClient(config)
        clients.push(c)
        return c
      },
    })

    manager.connect()
    const oldClient = clients[0]!
    await manager.deactivate()

    manager.connect()
    const newClient = clients[1]!
    await newClient.simulateConnect()

    oldClient.simulateStompError('Invalid authentication token')
    assert.equal(refreshCalls, 0)
    assert.equal(manager.getStatus().state, 'connected')
  })

  it('4 & 5. reconnect waits for in-flight refresh promise and uses refreshed token', async () => {
    let token: string | null = 'expired-token'
    let refreshCalls = 0
    const refreshDeferred = createDeferred<AuthResponse>()
    let client: MockStompClient | null = null

    const manager = new WebSocketManager({
      brokerURL: 'ws://localhost:5173/ws',
      getAccessToken: () => token,
      getSessionEpoch: () => 1,
      refreshSession: async () => {
        refreshCalls += 1
        return refreshDeferred.promise
      },
      createClient: (config) => {
        client = new MockStompClient(config)
        return client
      },
    })

    manager.connect()
    await client!.simulateConnect()

    // STOMP auth error starts refresh
    client!.simulateStompError('Invalid authentication token')
    assert.equal(refreshCalls, 1)

    // Reconnect attempt fires BEFORE refresh resolves
    let reconnectResolved = false
    const reconnectPromise = client!.simulateConnect().then(() => {
      reconnectResolved = true
    })

    // Give microtasks a tick: beforeConnect must still be waiting on refreshDeferred
    await Promise.resolve()
    assert.equal(reconnectResolved, false)
    assert.equal(client!.connectHeaders.Authorization, 'Bearer expired-token')

    // Now resolve refresh with the fresh token
    token = 'fresh-refreshed-token'
    refreshDeferred.resolve(makeAuthResponse('fresh-refreshed-token'))
    await reconnectPromise

    assert.equal(reconnectResolved, true)
    assert.equal(refreshCalls, 1)
    assert.equal(client!.connectHeaders.Authorization, 'Bearer fresh-refreshed-token')
    assert.equal(manager.getStatus().state, 'connected')
  })

  it('6. failed refresh prevents CONNECT using stale token', async () => {
    const token: string | null = 'expired-token'
    const refreshDeferred = createDeferred<AuthResponse>()
    let client: MockStompClient | null = null

    const manager = new WebSocketManager({
      brokerURL: 'ws://localhost:5173/ws',
      getAccessToken: () => token,
      getSessionEpoch: () => 1,
      refreshSession: async () => refreshDeferred.promise,
      createClient: (config) => {
        client = new MockStompClient(config)
        return client
      },
    })

    manager.connect()
    await client!.simulateConnect()
    client!.connectHeaders = {}

    client!.simulateStompError('Authentication required')
    const reconnectPromise = client!.simulateConnect()

    refreshDeferred.reject(new Error('Refresh token expired'))
    await reconnectPromise

    assert.equal(client!.connectHeaders.Authorization, undefined)
    assert.equal(client!.active, false)
    assert.equal(manager.getStatus().state, 'error')
    assert.equal(manager.getStatus().errorKind, 'auth')
  })

  it('7. does not reuse an active client from an older session epoch', async () => {
    let epoch = 1
    let token = 'token-user-1'
    const clients: MockStompClient[] = []

    const manager = new WebSocketManager({
      brokerURL: 'ws://localhost:5173/ws',
      getAccessToken: () => token,
      getSessionEpoch: () => epoch,
      refreshSession: async () => makeAuthResponse(token),
      createClient: (config) => {
        const c = new MockStompClient(config)
        clients.push(c)
        return c
      },
    })

    manager.connect()
    await clients[0]!.simulateConnect()
    assert.equal(clients[0]!.active, true)

    // Session epoch changes (e.g. new login) without explicit deactivate
    epoch = 2
    token = 'token-user-2'
    manager.connect()

    assert.equal(clients.length, 2)
    assert.equal(clients[0]!.active, false)
    assert.equal(clients[1]!.active, true)

    await clients[1]!.simulateConnect()
    assert.equal(clients[1]!.connectHeaders.Authorization, 'Bearer token-user-2')
    assert.equal(manager.getStatus().state, 'connected')
  })

  it('8, 9, 10 & 12. supports multiple consumers per destination, partial unsubscribe, final cleanup, and error isolation', async () => {
    let client: MockStompClient | null = null
    const manager = new WebSocketManager({
      brokerURL: 'ws://localhost:5173/ws',
      getAccessToken: () => 'valid-token',
      getSessionEpoch: () => 1,
      refreshSession: async () => makeAuthResponse('valid-token'),
      createClient: (config) => {
        client = new MockStompClient(config)
        return client
      },
    })

    manager.connect()
    await client!.simulateConnect()

    const receivedA: string[] = []
    const receivedB: string[] = []

    const unsubA = manager.subscribe('/topic/workspaces/ws-1/events', (msg) => {
      receivedA.push(msg.body)
      throw new Error('Consumer A exploded')
    })
    const unsubB = manager.subscribe('/topic/workspaces/ws-1/events', (msg) => {
      receivedB.push(msg.body)
    })

    // Only ONE underlying STOMP subscription
    assert.deepEqual(client!.subscribedDestinations, ['/topic/workspaces/ws-1/events'])
    assert.equal(manager.getActiveSubscriptionCount(), 1)

    // Throwing handler A does not prevent handler B from receiving
    client!.simulateMessage('/topic/workspaces/ws-1/events', 'evt-1')
    assert.deepEqual(receivedA, ['evt-1'])
    assert.deepEqual(receivedB, ['evt-1'])

    // Unsubscribing A preserves B and the underlying STOMP subscription
    unsubA()
    assert.equal(client!.unsubscribedDestinations.length, 0)
    assert.equal(manager.getActiveSubscriptionCount(), 1)

    client!.simulateMessage('/topic/workspaces/ws-1/events', 'evt-2')
    assert.deepEqual(receivedA, ['evt-1'])
    assert.deepEqual(receivedB, ['evt-1', 'evt-2'])

    // Unsubscribing B (last consumer) removes the underlying STOMP subscription
    unsubB()
    assert.deepEqual(client!.unsubscribedDestinations, ['/topic/workspaces/ws-1/events'])
    assert.equal(manager.getActiveSubscriptionCount(), 0)
    assert.equal(manager.getDesiredSubscriptionCount(), 0)
  })

  it('11. restores one underlying subscription and all remaining handlers on reconnect', async () => {
    let client: MockStompClient | null = null
    const manager = new WebSocketManager({
      brokerURL: 'ws://localhost:5173/ws',
      getAccessToken: () => 'valid-token',
      getSessionEpoch: () => 1,
      refreshSession: async () => makeAuthResponse('valid-token'),
      createClient: (config) => {
        client = new MockStompClient(config)
        return client
      },
    })

    const received1: string[] = []
    const received2: string[] = []
    const unsub1 = manager.subscribe('/user/queue/notifications', (m) => received1.push(m.body))
    manager.subscribe('/user/queue/notifications', (m) => received2.push(m.body))

    manager.connect()
    await client!.simulateConnect()
    assert.deepEqual(client!.subscribedDestinations, ['/user/queue/notifications'])

    // Socket closes; consumer 1 unsubscribes while reconnecting
    client!.simulateWebSocketClose()
    assert.equal(manager.getActiveSubscriptionCount(), 0)
    unsub1()

    // Reconnects: restores exactly one underlying STOMP subscription for remaining consumer 2
    await client!.simulateConnect()
    assert.deepEqual(client!.subscribedDestinations, [
      '/user/queue/notifications',
      '/user/queue/notifications',
    ])
    assert.equal(manager.getActiveSubscriptionCount(), 1)

    client!.simulateMessage('/user/queue/notifications', 'notif-after-reconnect')
    assert.deepEqual(received1, [])
    assert.deepEqual(received2, ['notif-after-reconnect'])
  })

  it('supports StrictMode-safe mount -> deactivate -> remount -> connect lifecycle', async () => {
    const clients: MockStompClient[] = []

    const manager = new WebSocketManager({
      brokerURL: 'ws://localhost:5173/ws',
      getAccessToken: () => 'valid-token',
      getSessionEpoch: () => 1,
      refreshSession: async () => makeAuthResponse('valid-token'),
      createClient: (config) => {
        const c = new MockStompClient(config)
        clients.push(c)
        return c
      },
    })

    manager.connect()
    assert.equal(clients.length, 1)
    assert.equal(clients[0]!.active, true)

    await manager.deactivate()
    assert.equal(clients[0]!.active, false)
    assert.equal(manager.getStatus().state, 'disconnected')

    manager.connect()
    assert.equal(clients.length, 2)
    await clients[1]!.simulateConnect()
    assert.equal(clients[1]!.active, true)
    assert.equal(manager.getStatus().state, 'connected')
  })
})

describe('resolveWebSocketBrokerUrl (Phase 16.8B2)', () => {
  it('uses same-origin /ws in development even when an absolute VITE_WS_URL is configured', () => {
    const resolvedHttp = resolveWebSocketBrokerUrl({
      isDev: true,
      configuredUrl: 'ws://localhost:8080/ws',
      location: { protocol: 'http:', host: '127.0.0.1:5173' },
    })
    assert.equal(resolvedHttp, 'ws://127.0.0.1:5173/ws')

    const resolvedHttps = resolveWebSocketBrokerUrl({
      isDev: true,
      configuredUrl: 'ws://localhost:8080/ws',
      location: { protocol: 'https:', host: 'dev.example.test' },
    })
    assert.equal(resolvedHttps, 'wss://dev.example.test/ws')
  })

  it('uses same-origin /ws in development when VITE_WS_URL is absent', () => {
    const resolved = resolveWebSocketBrokerUrl({
      isDev: true,
      configuredUrl: undefined,
      location: { protocol: 'http:', host: '127.0.0.1:5173' },
    })
    assert.equal(resolved, 'ws://127.0.0.1:5173/ws')

    const noLocation = resolveWebSocketBrokerUrl({
      isDev: true,
      configuredUrl: undefined,
      location: undefined,
    })
    assert.equal(noLocation, '/ws')
  })

  it('honors explicit ws:// and wss:// VITE_WS_URL values in production', () => {
    const wsUrl = resolveWebSocketBrokerUrl({
      isDev: false,
      configuredUrl: 'ws://api.example.com:8080/ws',
      location: { protocol: 'http:', host: 'app.example.com' },
    })
    assert.equal(wsUrl, 'ws://api.example.com:8080/ws')

    const wssUrl = resolveWebSocketBrokerUrl({
      isDev: false,
      configuredUrl: 'wss://api.example.com/ws',
      location: { protocol: 'https:', host: 'app.example.com' },
    })
    assert.equal(wssUrl, 'wss://api.example.com/ws')
  })

  it('falls back to same-origin /ws in production when VITE_WS_URL is absent', () => {
    const httpFallback = resolveWebSocketBrokerUrl({
      isDev: false,
      configuredUrl: undefined,
      location: { protocol: 'http:', host: 'app.example.com' },
    })
    assert.equal(httpFallback, 'ws://app.example.com/ws')

    const httpsFallback = resolveWebSocketBrokerUrl({
      isDev: false,
      configuredUrl: undefined,
      location: { protocol: 'https:', host: 'app.example.com' },
    })
    assert.equal(httpsFallback, 'wss://app.example.com/ws')

    const noLocationFallback = resolveWebSocketBrokerUrl({
      isDev: false,
      configuredUrl: undefined,
      location: undefined,
    })
    assert.equal(noLocationFallback, '/ws')
  })

  it('normalizes whitespace/relative paths and falls back safely on invalid production URLs', () => {
    assert.equal(
      resolveWebSocketBrokerUrl({
        isDev: false,
        configuredUrl: '  wss://api.example.com/ws  ',
        location: { protocol: 'https:', host: 'app.example.com' },
      }),
      'wss://api.example.com/ws',
    )

    assert.equal(
      resolveWebSocketBrokerUrl({
        isDev: false,
        configuredUrl: '/custom-ws',
        location: { protocol: 'https:', host: 'app.example.com' },
      }),
      'wss://app.example.com/custom-ws',
    )

    assert.equal(
      resolveWebSocketBrokerUrl({
        isDev: false,
        configuredUrl: '   ',
        location: { protocol: 'https:', host: 'app.example.com' },
      }),
      'wss://app.example.com/ws',
    )

    assert.equal(
      resolveWebSocketBrokerUrl({
        isDev: false,
        configuredUrl: 'http://not-a-ws-scheme.example.com/ws',
        location: { protocol: 'https:', host: 'app.example.com' },
      }),
      'wss://app.example.com/ws',
    )

    assert.equal(
      resolveWebSocketBrokerUrl({
        isDev: false,
        configuredUrl: 'not a valid url',
        location: { protocol: 'http:', host: 'app.example.com' },
      }),
      'ws://app.example.com/ws',
    )
  })
})
