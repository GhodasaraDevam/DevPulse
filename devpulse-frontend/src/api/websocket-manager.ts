import {
  Client,
  ReconnectionTimeMode,
  type IFrame,
  type IMessage,
  type StompConfig,
  type StompSubscription,
} from '@stomp/stompjs'
import {
  getApiAccessToken,
  getApiSessionEpoch,
  refreshSession,
} from './client.ts'
import type { AuthResponse } from '../types/auth.ts'

export type RealtimeConnectionState =
  | 'disconnected'
  | 'connecting'
  | 'connected'
  | 'reconnecting'
  | 'error'

export type RealtimeErrorKind = 'auth' | 'network' | 'stomp' | null

export interface RealtimeStatusSnapshot {
  state: RealtimeConnectionState
  error: string | null
  errorKind: RealtimeErrorKind
}

export type StompMessageHandler = (message: IMessage) => void
export type RealtimeStatusListener = (snapshot: RealtimeStatusSnapshot) => void

export interface StompClientLike {
  active: boolean
  connected: boolean
  connectHeaders: Record<string, string>
  beforeConnect?: (client: Client) => void | Promise<void>
  onConnect?: (frame: IFrame) => void
  onDisconnect?: (frame: IFrame) => void
  onStompError?: (frame: IFrame) => void
  onWebSocketClose?: (event: CloseEvent) => void
  onWebSocketError?: (event: Event) => void
  activate: () => void
  deactivate: () => Promise<void>
  subscribe: (destination: string, callback: StompMessageHandler) => StompSubscription
}

export interface WebSocketManagerDeps {
  brokerURL?: string
  getAccessToken?: () => string | null
  refreshSession?: () => Promise<AuthResponse>
  getSessionEpoch?: () => number
  createClient?: (config: StompConfig) => StompClientLike
  heartbeatServerMs?: number
  heartbeatClientMs?: number
  reconnectDelayMs?: number
  maxReconnectDelayMs?: number
}

const DEFAULT_HEARTBEAT_MS = 10_000
const DEFAULT_RECONNECT_DELAY_MS = 2_000
const DEFAULT_MAX_RECONNECT_DELAY_MS = 30_000

export interface ResolveWebSocketUrlOptions {
  isDev?: boolean
  configuredUrl?: string
  location?: Pick<Location, 'protocol' | 'host'>
}

function resolveSameOriginWebSocketUrl(
  location?: Pick<Location, 'protocol' | 'host'>,
): string {
  if (location && location.host) {
    const protocol = location.protocol === 'https:' ? 'wss:' : 'ws:'
    return `${protocol}//${location.host}/ws`
  }
  return '/ws'
}

export function resolveWebSocketBrokerUrl(options?: ResolveWebSocketUrlOptions): string {
  const isDev = options?.isDev ?? Boolean(import.meta.env?.DEV)
  const location =
    options && 'location' in options
      ? options.location
      : typeof window !== 'undefined'
        ? window.location
        : undefined

  // In development, always route through the same-origin Vite /ws proxy.
  if (isDev) {
    return resolveSameOriginWebSocketUrl(location)
  }

  const configured = (
    options && 'configuredUrl' in options ? options.configuredUrl : import.meta.env?.VITE_WS_URL
  )?.trim()

  if (configured) {
    if (configured.startsWith('/')) {
      if (location && location.host) {
        const protocol = location.protocol === 'https:' ? 'wss:' : 'ws:'
        return `${protocol}//${location.host}${configured}`
      }
      return configured
    }

    try {
      const parsed = new URL(configured)
      if (parsed.protocol === 'ws:' || parsed.protocol === 'wss:') {
        return configured
      }
    } catch {
      // Invalid URL in VITE_WS_URL falls back to same-origin /ws.
    }
  }

  return resolveSameOriginWebSocketUrl(location)
}

function isStompAuthFailure(frame: IFrame): boolean {
  const message = `${frame.headers?.message ?? ''} ${frame.body ?? ''}`.toLowerCase()
  return (
    message.includes('authentication') ||
    message.includes('unauthorized') ||
    message.includes('invalid authentication token') ||
    message.includes('access denied') ||
    message.includes('jwt') ||
    message.includes('expired') ||
    message.includes('401')
  )
}

export class WebSocketManager {
  private readonly brokerURL: string
  private readonly getAccessToken: () => string | null
  private readonly performRefresh: () => Promise<AuthResponse>
  private readonly getSessionEpoch: () => number
  private readonly createClient: (config: StompConfig) => StompClientLike
  private readonly heartbeatServerMs: number
  private readonly heartbeatClientMs: number
  private readonly reconnectDelayMs: number
  private readonly maxReconnectDelayMs: number

  private client: StompClientLike | null = null
  private isDesiredConnected = false
  private activeEpoch = 0
  private authRefreshAttempted = false
  private needsAuthRefresh = false
  private inflightAuthRefresh: Promise<void> | null = null
  private status: RealtimeStatusSnapshot = {
    state: 'disconnected',
    error: null,
    errorKind: null,
  }

  private readonly statusListeners = new Set<RealtimeStatusListener>()
  private readonly desiredSubscriptions = new Map<string, Set<StompMessageHandler>>()
  private readonly activeSubscriptions = new Map<string, StompSubscription>()

  constructor(deps: WebSocketManagerDeps = {}) {
    this.brokerURL = deps.brokerURL ?? resolveWebSocketBrokerUrl()
    this.getAccessToken = deps.getAccessToken ?? getApiAccessToken
    this.performRefresh = deps.refreshSession ?? refreshSession
    this.getSessionEpoch = deps.getSessionEpoch ?? getApiSessionEpoch
    this.createClient = deps.createClient ?? ((config) => new Client(config))
    this.heartbeatServerMs = deps.heartbeatServerMs ?? DEFAULT_HEARTBEAT_MS
    this.heartbeatClientMs = deps.heartbeatClientMs ?? DEFAULT_HEARTBEAT_MS
    this.reconnectDelayMs = deps.reconnectDelayMs ?? DEFAULT_RECONNECT_DELAY_MS
    this.maxReconnectDelayMs = deps.maxReconnectDelayMs ?? DEFAULT_MAX_RECONNECT_DELAY_MS
  }

  getStatus(): RealtimeStatusSnapshot {
    return this.status
  }

  onStatusChange(listener: RealtimeStatusListener): () => void {
    this.statusListeners.add(listener)
    return () => {
      this.statusListeners.delete(listener)
    }
  }

  connect(): void {
    const token = this.getAccessToken()
    if (!token) {
      return
    }

    const currentEpoch = this.getSessionEpoch()
    if (this.client && this.activeEpoch !== currentEpoch) {
      const staleClient = this.client
      this.client = null
      this.clearActiveSubscriptions()
      this.inflightAuthRefresh = null
      if (staleClient.active) {
        void staleClient.deactivate().catch(() => {
          // Ignore teardown errors on stale session client.
        })
      }
    }

    if (this.client?.active && this.isDesiredConnected && this.activeEpoch === currentEpoch) {
      return
    }

    this.isDesiredConnected = true
    this.activeEpoch = currentEpoch
    this.authRefreshAttempted = false
    this.needsAuthRefresh = false

    if (!this.client) {
      this.client = this.buildClient()
    }

    if (this.client.active) {
      return
    }

    this.setStatus({
      state: 'connecting',
      error: null,
      errorKind: null,
    })
    this.client.activate()
  }

  async deactivate(): Promise<void> {
    this.isDesiredConnected = false
    this.authRefreshAttempted = false
    this.needsAuthRefresh = false
    this.inflightAuthRefresh = null
    this.clearActiveSubscriptions()
    this.desiredSubscriptions.clear()

    const currentClient = this.client
    this.client = null

    this.setStatus({
      state: 'disconnected',
      error: null,
      errorKind: null,
    })

    if (currentClient?.active) {
      try {
        await currentClient.deactivate()
      } catch {
        // Ignore teardown errors during deactivation.
      }
    }
  }

  subscribe(destination: string, handler: StompMessageHandler): () => void {
    if (!destination) {
      return () => {}
    }

    let handlers = this.desiredSubscriptions.get(destination)
    if (!handlers) {
      handlers = new Set()
      this.desiredSubscriptions.set(destination, handlers)
    }
    handlers.add(handler)

    if (this.client?.connected && this.isDesiredConnected && !this.activeSubscriptions.has(destination)) {
      this.activateSubscription(destination)
    }

    return () => {
      const currentHandlers = this.desiredSubscriptions.get(destination)
      if (!currentHandlers) {
        return
      }
      currentHandlers.delete(handler)
      if (currentHandlers.size === 0) {
        this.desiredSubscriptions.delete(destination)
        const activeSub = this.activeSubscriptions.get(destination)
        if (activeSub) {
          this.activeSubscriptions.delete(destination)
          try {
            activeSub.unsubscribe()
          } catch {
            // Ignore errors if socket already closed.
          }
        }
      }
    }
  }

  getActiveSubscriptionCount(): number {
    return this.activeSubscriptions.size
  }

  getDesiredSubscriptionCount(): number {
    return this.desiredSubscriptions.size
  }

  private buildClient(): StompClientLike {
    const client = this.createClient({
      brokerURL: this.brokerURL,
      reconnectDelay: this.reconnectDelayMs,
      maxReconnectDelay: this.maxReconnectDelayMs,
      reconnectTimeMode: ReconnectionTimeMode.EXPONENTIAL,
      heartbeatIncoming: this.heartbeatServerMs,
      heartbeatOutgoing: this.heartbeatClientMs,
      debug: () => {
        // Silence STOMP debug frame logging so auth headers/tokens are never logged.
      },
      beforeConnect: async () => {
        if (
          this.client !== client ||
          !this.isDesiredConnected ||
          this.getSessionEpoch() !== this.activeEpoch
        ) {
          await this.abortStaleClient(client)
          return
        }

        if (this.inflightAuthRefresh) {
          try {
            const stillValid = await this.runControlledAuthRefresh(client, this.activeEpoch)
            if (!stillValid) return
          } catch {
            await this.handleFatalAuthFailure(client)
            return
          }
        }

        let token = this.getAccessToken()
        if ((!token || this.needsAuthRefresh) && !this.authRefreshAttempted) {
          this.authRefreshAttempted = true
          try {
            const stillValid = await this.runControlledAuthRefresh(client, this.activeEpoch)
            if (!stillValid) return
          } catch {
            await this.handleFatalAuthFailure(client)
            return
          }
          this.needsAuthRefresh = false
          token = this.getAccessToken()
        }

        if (
          this.client !== client ||
          !this.isDesiredConnected ||
          this.getSessionEpoch() !== this.activeEpoch
        ) {
          await this.abortStaleClient(client)
          return
        }

        if (!token || this.needsAuthRefresh) {
          await this.handleFatalAuthFailure(client)
          return
        }

        client.connectHeaders = {
          Authorization: `Bearer ${token}`,
        }
      },
      onConnect: () => {
        if (this.client !== client) {
          return
        }
        if (!this.isDesiredConnected || this.getSessionEpoch() !== this.activeEpoch) {
          void this.abortStaleClient(client)
          return
        }

        this.authRefreshAttempted = false
        this.needsAuthRefresh = false
        this.setStatus({
          state: 'connected',
          error: null,
          errorKind: null,
        })
        this.syncAllSubscriptions()
      },
      onDisconnect: () => {
        if (this.client !== client) {
          return
        }
        this.clearActiveSubscriptions()
        if (!this.isDesiredConnected) {
          this.setStatus({
            state: 'disconnected',
            error: null,
            errorKind: null,
          })
        }
      },
      onStompError: (frame) => {
        if (
          this.client !== client ||
          !this.isDesiredConnected ||
          this.getSessionEpoch() !== this.activeEpoch
        ) {
          return
        }

        if (isStompAuthFailure(frame)) {
          if (!this.authRefreshAttempted) {
            this.authRefreshAttempted = true
            this.needsAuthRefresh = true
            const expectedEpoch = this.activeEpoch
            this.setStatus({
              state: 'reconnecting',
              error: 'Authentication expired, refreshing session...',
              errorKind: 'auth',
            })
            void this.runControlledAuthRefresh(client, expectedEpoch)
              .then((stillValid) => {
                if (stillValid) {
                  this.needsAuthRefresh = false
                }
              })
              .catch(() => this.handleFatalAuthFailure(client))
            return
          }

          void this.handleFatalAuthFailure(client)
          return
        }

        this.setStatus({
          state: 'error',
          error: frame.headers?.message || 'Real-time connection error',
          errorKind: 'stomp',
        })
      },
      onWebSocketError: () => {
        if (
          this.client !== client ||
          !this.isDesiredConnected ||
          this.getSessionEpoch() !== this.activeEpoch
        ) {
          return
        }
        this.setStatus({
          state: 'reconnecting',
          error: 'WebSocket connection error',
          errorKind: 'network',
        })
      },
      onWebSocketClose: () => {
        if (this.client !== client) {
          return
        }
        this.clearActiveSubscriptions()
        if (!this.isDesiredConnected || this.getSessionEpoch() !== this.activeEpoch) {
          this.setStatus({
            state: 'disconnected',
            error: null,
            errorKind: null,
          })
          return
        }
        if (this.status.state !== 'error') {
          this.setStatus({
            state: 'reconnecting',
            error: this.status.error,
            errorKind: this.status.errorKind,
          })
        }
      },
    })

    return client
  }

  private async runControlledAuthRefresh(
    expectedClient: StompClientLike,
    expectedEpoch: number,
  ): Promise<boolean> {
    if (!this.inflightAuthRefresh) {
      this.inflightAuthRefresh = this.performRefresh()
        .then(() => undefined)
        .finally(() => {
          this.inflightAuthRefresh = null
        })
    }

    await this.inflightAuthRefresh

    if (
      this.client !== expectedClient ||
      !this.isDesiredConnected ||
      this.getSessionEpoch() !== expectedEpoch
    ) {
      if (this.client === expectedClient) {
        await this.abortStaleClient(expectedClient)
      }
      return false
    }

    return true
  }

  private async abortStaleClient(client: StompClientLike): Promise<void> {
    if (this.client === client) {
      this.isDesiredConnected = false
      this.client = null
      this.clearActiveSubscriptions()
      this.setStatus({
        state: 'disconnected',
        error: null,
        errorKind: null,
      })
    }
    if (client.active) {
      try {
        await client.deactivate()
      } catch {
        // Ignore teardown errors.
      }
    }
  }

  private async handleFatalAuthFailure(client: StompClientLike): Promise<void> {
    if (this.client !== client) {
      return
    }
    this.isDesiredConnected = false
    this.needsAuthRefresh = false
    this.inflightAuthRefresh = null
    this.clearActiveSubscriptions()
    this.desiredSubscriptions.clear()
    this.client = null
    if (client.active) {
      try {
        await client.deactivate()
      } catch {
        // Ignore teardown errors.
      }
    }
    this.setStatus({
      state: 'error',
      error: 'Real-time authentication failed',
      errorKind: 'auth',
    })
  }

  private syncAllSubscriptions(): void {
    if (!this.client?.connected || !this.isDesiredConnected) {
      return
    }
    for (const destination of this.desiredSubscriptions.keys()) {
      if (!this.activeSubscriptions.has(destination)) {
        this.activateSubscription(destination)
      }
    }
  }

  private activateSubscription(destination: string): void {
    if (!this.client?.connected) return
    if (this.activeSubscriptions.has(destination)) return
    const sub = this.client.subscribe(destination, (message) => {
      this.dispatchMessage(destination, message)
    })
    this.activeSubscriptions.set(destination, sub)
  }

  private dispatchMessage(destination: string, message: IMessage): void {
    const handlers = this.desiredSubscriptions.get(destination)
    if (!handlers || handlers.size === 0) {
      return
    }
    for (const handler of [...handlers]) {
      try {
        handler(message)
      } catch {
        // Isolate consumer handler errors so remaining handlers still receive the message.
      }
    }
  }

  private clearActiveSubscriptions(): void {
    for (const sub of this.activeSubscriptions.values()) {
      try {
        sub.unsubscribe()
      } catch {
        // Ignore unsubscribe errors on closed sockets.
      }
    }
    this.activeSubscriptions.clear()
  }

  private setStatus(next: RealtimeStatusSnapshot): void {
    if (
      this.status.state === next.state &&
      this.status.error === next.error &&
      this.status.errorKind === next.errorKind
    ) {
      return
    }
    this.status = next
    for (const listener of this.statusListeners) {
      listener(next)
    }
  }
}
