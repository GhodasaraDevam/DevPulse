import assert from 'node:assert/strict'
import { after, before, beforeEach, describe, it } from 'node:test'
import React, { act } from 'react'
import type { Root } from 'react-dom/client'
import { mkdtempSync, rmSync, writeFileSync } from 'node:fs'
import path from 'node:path'
import { pathToFileURL } from 'node:url'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { AxiosError, type AxiosAdapter, type InternalAxiosRequestConfig } from 'axios'
import { rolldown } from 'rolldown'

// Minimal DOM shim for testing React 19 GitHub components in Node.
class ShimNode {
  nodeType: number
  nodeName: string
  parentNode: ShimNode | null = null
  childNodes: ShimNode[] = []
  ownerDocument: ShimDocument

  constructor(nodeType: number, nodeName: string, ownerDocument: ShimDocument) {
    this.nodeType = nodeType
    this.nodeName = nodeName
    this.ownerDocument = ownerDocument
  }

  get parentElement(): ShimElement | null {
    return this.parentNode instanceof ShimElement ? this.parentNode : null
  }
  get firstChild(): ShimNode | null {
    return this.childNodes[0] ?? null
  }
  get lastChild(): ShimNode | null {
    return this.childNodes[this.childNodes.length - 1] ?? null
  }
  get nextSibling(): ShimNode | null {
    if (!this.parentNode) return null
    const siblings = this.parentNode.childNodes
    const idx = siblings.indexOf(this)
    return idx >= 0 && idx + 1 < siblings.length ? siblings[idx + 1] : null
  }
  get textContent(): string {
    return this.childNodes.map((c) => c.textContent).join('')
  }
  set textContent(value: string) {
    this.childNodes = []
    if (value !== '') {
      this.appendChild(this.ownerDocument.createTextNode(value))
    }
  }
  appendChild(child: ShimNode): ShimNode {
    if (child.parentNode) child.parentNode.removeChild(child)
    child.parentNode = this
    this.childNodes.push(child)
    return child
  }
  insertBefore(child: ShimNode, referenceNode: ShimNode | null): ShimNode {
    if (!referenceNode) return this.appendChild(child)
    if (child.parentNode) child.parentNode.removeChild(child)
    const idx = this.childNodes.indexOf(referenceNode)
    child.parentNode = this
    if (idx === -1) this.childNodes.push(child)
    else this.childNodes.splice(idx, 0, child)
    return child
  }
  removeChild(child: ShimNode): ShimNode {
    const idx = this.childNodes.indexOf(child)
    if (idx !== -1) {
      this.childNodes.splice(idx, 1)
      child.parentNode = null
    }
    return child
  }
  contains(node: ShimNode | null): boolean {
    let cur: ShimNode | null = node
    while (cur) {
      if (cur === this) return true
      cur = cur.parentNode
    }
    return false
  }
}

class ShimText extends ShimNode {
  data: string
  constructor(data: string, ownerDocument: ShimDocument) {
    super(3, '#text', ownerDocument)
    this.data = data
  }
  override get textContent(): string {
    return this.data
  }
  override set textContent(value: string) {
    this.data = value
  }
  get nodeValue(): string {
    return this.data
  }
  set nodeValue(value: string) {
    this.data = value
  }
}

class ShimComment extends ShimNode {
  data: string
  constructor(data: string, ownerDocument: ShimDocument) {
    super(8, '#comment', ownerDocument)
    this.data = data
  }
  override get textContent(): string {
    return ''
  }
}

class ShimEvent {
  type: string
  bubbles: boolean
  cancelable: boolean
  defaultPrevented = false
  target: unknown = null
  currentTarget: unknown = null
  constructor(type: string, init: { bubbles?: boolean; cancelable?: boolean } = {}) {
    this.type = type
    this.bubbles = Boolean(init.bubbles)
    this.cancelable = Boolean(init.cancelable)
  }
  preventDefault() {
    if (this.cancelable) this.defaultPrevented = true
  }
  stopPropagation() {}
}

type EventListenerFn = (event: ShimEvent) => void

class ShimElement extends ShimNode {
  tagName: string
  namespaceURI = 'http://www.w3.org/1999/xhtml'
  attributes = new Map<string, string>()
  style: Record<string, string> = {}
  listeners = new Map<string, Set<EventListenerFn>>()
  _value = ''

  constructor(tagName: string, ownerDocument: ShimDocument) {
    super(1, tagName.toUpperCase(), ownerDocument)
    this.tagName = tagName.toUpperCase()
  }

  get id(): string {
    return this.attributes.get('id') ?? ''
  }
  set id(v: string) {
    this.setAttribute('id', v)
  }
  get className(): string {
    return this.attributes.get('class') ?? ''
  }
  set className(v: string) {
    this.setAttribute('class', v)
  }
  get value(): string {
    return this._value
  }
  set value(v: string) {
    this._value = v == null ? '' : String(v)
  }
  get type(): string {
    return this.attributes.get('type') ?? (this.tagName === 'BUTTON' ? 'submit' : 'text')
  }
  set type(v: string) {
    this.setAttribute('type', v)
  }
  setAttribute(name: string, value: string) {
    this.attributes.set(name.toLowerCase(), String(value))
  }
  getAttribute(name: string): string | null {
    return this.attributes.get(name.toLowerCase()) ?? null
  }
  hasAttribute(name: string): boolean {
    return this.attributes.has(name.toLowerCase())
  }
  removeAttribute(name: string) {
    this.attributes.delete(name.toLowerCase())
  }
  addEventListener(type: string, listener: EventListenerFn) {
    let set = this.listeners.get(type)
    if (!set) {
      set = new Set()
      this.listeners.set(type, set)
    }
    set.add(listener)
  }
  removeEventListener(type: string, listener: EventListenerFn) {
    this.listeners.get(type)?.delete(listener)
  }
  dispatchEvent(event: ShimEvent): boolean {
    event.target = event.target ?? this
    const dispatchOn = (node: ShimNode) => {
      if (node instanceof ShimElement || node instanceof ShimDocument) {
        event.currentTarget = node
        const listeners = node.listeners.get(event.type)
        if (listeners) {
          for (const listener of [...listeners]) listener(event)
        }
      }
    }
    dispatchOn(this)
    if (event.bubbles) {
      let current: ShimNode | null = this.parentNode
      while (current) {
        dispatchOn(current)
        current = current.parentNode
      }
    }
    return !event.defaultPrevented
  }
  focus() {
    this.ownerDocument.activeElement = this
  }
  blur() {
    if (this.ownerDocument.activeElement === this) {
      this.ownerDocument.activeElement = this.ownerDocument.body
    }
  }
  click() {
    if (this.hasAttribute('disabled')) return
    this.dispatchEvent(new ShimEvent('click', { bubbles: true, cancelable: true }))
  }
  querySelectorAll(selector: string): ShimElement[] {
    const results: ShimElement[] = []
    const walk = (node: ShimNode) => {
      for (const child of node.childNodes) {
        if (child instanceof ShimElement) {
          if (matchesSimpleSelector(child, selector)) results.push(child)
          walk(child)
        }
      }
    }
    walk(this)
    return results
  }
  querySelector(selector: string): ShimElement | null {
    return this.querySelectorAll(selector)[0] ?? null
  }
}

function matchesSimpleSelector(el: ShimElement, selector: string): boolean {
  if (selector.startsWith('#')) {
    return el.id === selector.slice(1)
  }
  const attrMatch = /^\[([a-z0-9_-]+)(?:="([^"]*)")?\]$/i.exec(selector)
  if (attrMatch) {
    const [, attr, expected] = attrMatch
    const actual = el.getAttribute(attr)
    return expected === undefined ? actual !== null : actual === expected
  }
  return el.tagName.toLowerCase() === selector.toLowerCase()
}

class ShimDocument extends ShimNode {
  body: ShimElement
  head: ShimElement
  documentElement: ShimElement
  activeElement: ShimElement | null = null
  listeners = new Map<string, Set<EventListenerFn>>()
  oninput = null
  onchange = null

  constructor() {
    super(9, '#document', null as unknown as ShimDocument)
    this.ownerDocument = this
    this.documentElement = new ShimElement('html', this)
    this.head = new ShimElement('head', this)
    this.body = new ShimElement('body', this)
    this.documentElement.appendChild(this.head)
    this.documentElement.appendChild(this.body)
    this.appendChild(this.documentElement)
    this.activeElement = this.body
  }

  createElement(tag: string): ShimElement {
    return new ShimElement(tag, this)
  }
  createElementNS(_ns: string, tag: string): ShimElement {
    return new ShimElement(tag, this)
  }
  createTextNode(text: string): ShimText {
    return new ShimText(text, this)
  }
  createComment(text: string): ShimComment {
    return new ShimComment(text, this)
  }
  addEventListener(type: string, listener: EventListenerFn) {
    let set = this.listeners.get(type)
    if (!set) {
      set = new Set()
      this.listeners.set(type, set)
    }
    set.add(listener)
  }
  removeEventListener(type: string, listener: EventListenerFn) {
    this.listeners.get(type)?.delete(listener)
  }
  querySelector(selector: string): ShimElement | null {
    return this.body.querySelector(selector)
  }
  querySelectorAll(selector: string): ShimElement[] {
    return this.body.querySelectorAll(selector)
  }
}

function installDomShim(): ShimDocument {
  const doc = new ShimDocument()
  class ShimIFrameElement extends ShimElement {}
  const win = {
    document: doc,
    Event: ShimEvent,
    HTMLElement: ShimElement,
    HTMLInputElement: ShimElement,
    HTMLIFrameElement: ShimIFrameElement,
    SVGElement: ShimElement,
    Element: ShimElement,
    Node: ShimNode,
    location: { origin: 'http://localhost:5173', pathname: '/', search: '', hash: '' },
    addEventListener: () => {},
    removeEventListener: () => {},
    getComputedStyle: () => ({ getPropertyValue: () => '' }),
    requestAnimationFrame: (cb: () => void) => setTimeout(cb, 0),
    cancelAnimationFrame: (id: ReturnType<typeof setTimeout>) => clearTimeout(id),
    IS_REACT_ACT_ENVIRONMENT: true,
  }
  Object.assign(globalThis, {
    window: win,
    document: doc,
    Event: ShimEvent,
    HTMLElement: ShimElement,
    HTMLInputElement: ShimElement,
    HTMLIFrameElement: ShimIFrameElement,
    SVGElement: ShimElement,
    Element: ShimElement,
    Node: ShimNode,
    IS_REACT_ACT_ENVIRONMENT: true,
  })
  return doc
}

function makeAxiosResponse(config: InternalAxiosRequestConfig, status: number, data: unknown) {
  return {
    data,
    status,
    statusText: String(status),
    headers: {},
    config,
  }
}

function makeAxiosError(config: InternalAxiosRequestConfig, status: number, data: unknown) {
  return new AxiosError(
    `Request failed with status code ${status}`,
    'ERR_BAD_REQUEST',
    config,
    null,
    makeAxiosResponse(config, status, data),
  )
}

const SAMPLE_REPO = {
  id: 'conn-1',
  workspaceId: 'ws-1',
  projectId: 'proj-1',
  githubRepositoryId: 123456,
  ownerLogin: 'devpulse',
  repositoryName: 'core-api',
  fullName: 'devpulse/core-api',
  htmlUrl: 'https://github.com/devpulse/core-api',
  defaultBranch: 'main',
  installationId: 98765,
  connectionMode: 'MANUAL',
  active: true,
  createdAt: '2026-12-09T10:00:00Z',
  updatedAt: '2026-12-09T10:00:00Z',
}

async function flushUi(ms = 30) {
  await act(async () => {
    await new Promise((resolve) => setTimeout(resolve, ms))
  })
}

function setInputValue(doc: ShimDocument, id: string, value: string) {
  const input = doc.querySelector(`#${id}`)
  assert.ok(input, `Expected input #${id} to exist`)
  input._value = value
  const tracker = (input as unknown as { _valueTracker?: { setValue: (v: string) => void } })
    ._valueTracker
  if (tracker) {
    tracker.setValue('__force_change__')
  }
  input.dispatchEvent(new ShimEvent('input', { bubbles: true, cancelable: true }))
  input.dispatchEvent(new ShimEvent('change', { bubbles: true, cancelable: true }))
}

function clickButtonByText(doc: ShimDocument, text: string) {
  const button = doc
    .querySelectorAll('button')
    .find((btn) => btn.textContent.trim().includes(text))
  assert.ok(button, `Expected button containing "${text}" to exist`)
  button.click()
}

function submitForm(doc: ShimDocument) {
  const form = doc.querySelector('form')
  assert.ok(form, 'Expected form to exist')
  form.dispatchEvent(new ShimEvent('submit', { bubbles: true, cancelable: true }))
}

interface LoadedGitHubUi {
  ProjectGitHubSection: React.ComponentType<{
    workspaceId: string
    projectId: string
    canManageProject: boolean
  }>
  IssueGitHubReferencesSection: React.ComponentType<{
    workspaceId: string
    projectId: string
    issueId: string
  }>
  apiClient: typeof import('../src/api/client.ts').apiClient
  setApiAccessToken: typeof import('../src/api/client.ts').setApiAccessToken
  resetApiAuthState: typeof import('../src/api/client.ts').resetApiAuthState
}

let tempDir: string
let loaded: LoadedGitHubUi
let createRoot: typeof import('react-dom/client').createRoot

before(async () => {
  installDomShim()
  const reactDomClient = await import('react-dom/client')
  createRoot = reactDomClient.createRoot

  tempDir = mkdtempSync(path.join(process.cwd(), '.tmp-github-ui-test-'))
  const entryFile = path.join(tempDir, 'entry.ts')
  const outDir = path.join(tempDir, 'out')

  writeFileSync(
    entryFile,
    `export { ProjectGitHubSection } from ${JSON.stringify(
      path.resolve(process.cwd(), 'src/features/github/components/project-github-section.tsx'),
    )}
export { IssueGitHubReferencesSection } from ${JSON.stringify(
      path.resolve(process.cwd(), 'src/features/github/components/issue-github-references-section.tsx'),
    )}
export { apiClient, setApiAccessToken, resetApiAuthState } from ${JSON.stringify(
      path.resolve(process.cwd(), 'src/api/client.ts'),
    )}
`,
  )

  const bundle = await rolldown({
    input: entryFile,
    external: [
      'react',
      'react/jsx-runtime',
      'react-dom',
      '@tanstack/react-query',
      'axios',
      'lucide-react',
      'clsx',
      'tailwind-merge',
      'class-variance-authority',
    ],
    resolve: {
      alias: {
        '@': path.resolve(process.cwd(), 'src'),
      },
    },
  })

  await bundle.write({
    dir: outDir,
    format: 'esm',
    entryFileNames: 'bundle.mjs',
  })
  await bundle.close()

  loaded = (await import(pathToFileURL(path.join(outDir, 'bundle.mjs')).href)) as LoadedGitHubUi
})

after(() => {
  if (tempDir) {
    rmSync(tempDir, { recursive: true, force: true })
  }
})

describe('ProjectGitHubSection & Connect/Disconnect UI (Phase 16.11C)', () => {
  let doc: ShimDocument
  let container: ShimElement
  let root: Root
  let queryClient: QueryClient

  beforeEach(() => {
    doc = installDomShim()
    container = doc.createElement('div')
    doc.body.appendChild(container)
    root = createRoot(container as unknown as HTMLElement)
    queryClient = new QueryClient({
      defaultOptions: {
        queries: { retry: false },
        mutations: { retry: false },
      },
    })
    loaded.resetApiAuthState()
    loaded.setApiAccessToken('valid-token')
  })

  function renderSection(canManageProject: boolean) {
    act(() => {
      root.render(
        React.createElement(
          QueryClientProvider,
          { client: queryClient },
          React.createElement(loaded.ProjectGitHubSection, {
            workspaceId: 'ws-1',
            projectId: 'proj-1',
            canManageProject,
          }),
        ),
      )
    })
  }

  it('shows loading state initially, then connected repository details and safe external link', async () => {
    let resolveGet!: (val: unknown) => void
    loaded.apiClient.defaults.adapter = ((config: InternalAxiosRequestConfig) => {
      if (config.url?.endsWith('/github/app/status')) {
        return Promise.resolve(
          makeAxiosResponse(config, 200, {
            appEnabled: false,
            manualConnectionEnabled: true,
            installationConnected: false,
            githubInstallationId: null,
            accountLogin: null,
            accountType: null,
            status: null,
          }),
        )
      }
      if (config.url?.endsWith('/webhook-health')) {
        return Promise.resolve(
          makeAxiosResponse(config, 200, {
            connected: true,
            totalDeliveries: 0,
            countsByStatus: { RECEIVED: 0, PROCESSING: 0, PROCESSED: 0, FAILED: 0 },
            lastReceivedAt: null,
            lastProcessedAt: null,
            recentFailures: [],
          }),
        )
      }
      if (config.url?.endsWith('/github')) {
        return new Promise((resolve) => {
          resolveGet = () => resolve(makeAxiosResponse(config, 200, SAMPLE_REPO))
        })
      }
      return Promise.reject(makeAxiosError(config, 404, { error: 'not_found', message: 'Not found' }))
    }) as AxiosAdapter

    renderSection(true)
    await flushUi(5)
    assert.ok(doc.body.textContent.includes('Loading GitHub repository...'))
    assert.ok(resolveGet)

    await act(async () => {
      resolveGet(null)
    })
    await flushUi()

    const text = doc.body.textContent
    assert.ok(text.includes('Connected'))
    assert.ok(text.includes('devpulse/core-api'))
    assert.ok(text.includes('main'))
    assert.ok(!text.includes('98765'), 'Should not expose installationId in the repository card')

    const link = doc.querySelector('a')
    assert.ok(link)
    assert.equal(link.getAttribute('href'), 'https://github.com/devpulse/core-api')
    assert.equal(link.getAttribute('target'), '_blank')
    assert.equal(link.getAttribute('rel'), 'noopener noreferrer')

    act(() => root.unmount())
  })

  it('shows read-only repository details for MEMBER without Connect or Disconnect actions', async () => {
    let connected = true
    loaded.apiClient.defaults.adapter = (async (config) => {
      if (connected) return makeAxiosResponse(config, 200, SAMPLE_REPO)
      throw makeAxiosError(config, 404, { error: 'not_found', message: 'Not found' })
    }) as AxiosAdapter

    renderSection(false)
    await flushUi()

    assert.ok(doc.body.textContent.includes('devpulse/core-api'))
    assert.equal(
      doc.querySelectorAll('button').some((b) => b.textContent.includes('Disconnect repository')),
      false,
    )

    act(() => root.unmount())

    // Also verify not-connected state for MEMBER has no Connect button
    connected = false
    queryClient.clear()
    root = createRoot(container as unknown as HTMLElement)
    renderSection(false)
    await flushUi()

    assert.ok(doc.body.textContent.includes('No GitHub repository connected'))
    assert.equal(
      doc.querySelectorAll('button').some((b) => b.textContent.includes('Connect repository')),
      false,
    )

    act(() => root.unmount())
  })

  it('shows error state with Retry action and recovers on retry', async () => {
    let attempts = 0
    loaded.apiClient.defaults.adapter = (async (config) => {
      if (config.url?.endsWith('/github/app/status')) {
        return makeAxiosResponse(config, 200, {
          appEnabled: false,
          manualConnectionEnabled: true,
          installationConnected: false,
          githubInstallationId: null,
          accountLogin: null,
          accountType: null,
          status: null,
        })
      }
      if (config.url?.endsWith('/webhook-health')) {
        return makeAxiosResponse(config, 200, {
          connected: true,
          totalDeliveries: 0,
          countsByStatus: { RECEIVED: 0, PROCESSING: 0, PROCESSED: 0, FAILED: 0 },
          lastReceivedAt: null,
          lastProcessedAt: null,
          recentFailures: [],
        })
      }
      attempts += 1
      if (attempts === 1) {
        throw makeAxiosError(config, 403, { error: 'forbidden', message: 'Temporary failure' })
      }
      return makeAxiosResponse(config, 200, SAMPLE_REPO)
    }) as AxiosAdapter

    renderSection(true)
    await flushUi()

    assert.ok(doc.body.textContent.includes('Unable to load GitHub repository'))
    assert.ok(doc.body.textContent.includes('Temporary failure'))

    await act(async () => {
      clickButtonByText(doc, 'Retry')
    })
    await flushUi()

    assert.ok(doc.body.textContent.includes('devpulse/core-api'))
    assert.equal(attempts, 2)

    act(() => root.unmount())
  })

  it('validates ConnectGitHubDialog fields, displays backend disclosure, and handles 409/201', async () => {
    let postCalls = 0
    let shouldConflict = true

    loaded.apiClient.defaults.adapter = (async (config) => {
      if (config.method === 'get') {
        if (postCalls > 0 && !shouldConflict) {
          return makeAxiosResponse(config, 200, SAMPLE_REPO)
        }
        throw makeAxiosError(config, 404, { error: 'not_found', message: 'Not connected' })
      }
      if (config.method === 'post') {
        postCalls += 1
        if (shouldConflict) {
          throw makeAxiosError(config, 409, {
            error: 'conflict',
            message: 'Repository is already linked to another project',
          })
        }
        return makeAxiosResponse(config, 201, SAMPLE_REPO)
      }
      throw new Error(`Unexpected method ${config.method}`)
    }) as AxiosAdapter

    renderSection(true)
    await flushUi()

    await act(async () => {
      clickButtonByText(doc, 'Connect repository')
    })
    await flushUi()

    const dialogText = doc.body.textContent
    assert.ok(dialogText.includes('Repository details are entered manually'))
    assert.ok(dialogText.includes('does not verify repository existence, ownership, or access'))

    // Submit empty form -> client-side validation blocks POST
    await act(async () => {
      submitForm(doc)
    })
    await flushUi()
    assert.equal(postCalls, 0)
    assert.ok(doc.body.textContent.includes('GitHub repository ID is required'))

    // Fill inconsistent URL -> blocks POST
    await act(async () => {
      setInputValue(doc, 'connect-github-repo-id', '123456')
      setInputValue(doc, 'connect-github-owner', 'devpulse')
      setInputValue(doc, 'connect-github-repo-name', 'core-api')
      setInputValue(doc, 'connect-github-html-url', 'https://github.com/wrong-org/core-api')
    })
    await act(async () => {
      submitForm(doc)
    })
    await flushUi()
    assert.equal(postCalls, 0)
    assert.ok(
      doc.body.textContent.includes(
        'Repository URL owner and name must match the entered owner login and repository name',
      ),
      `Actual text: ${doc.body.textContent}`,
    )

    // Fix URL -> triggers POST -> 409 conflict displayed cleanly
    await act(async () => {
      setInputValue(doc, 'connect-github-html-url', 'https://github.com/devpulse/core-api')
    })
    await act(async () => {
      submitForm(doc)
    })
    await flushUi()
    assert.equal(postCalls, 1)
    assert.ok(doc.body.textContent.includes('Repository is already linked to another project'))
    assert.ok(!doc.body.textContent.includes('ERR_BAD_REQUEST'))

    // Retry with 201 -> closes dialog and shows connected repo
    shouldConflict = false
    await act(async () => {
      submitForm(doc)
    })
    await flushUi()
    assert.equal(postCalls, 2)
    assert.equal(doc.querySelector('[role="dialog"]'), null)
    assert.ok(doc.body.textContent.includes('devpulse/core-api'))

    act(() => root.unmount())
  })

  it('requires confirmation to disconnect, explains historical retention, handles 403, and disconnects on 204', async () => {
    let isConnected = true
    let denyDisconnect = true

    loaded.apiClient.defaults.adapter = (async (config) => {
      if (config.method === 'get') {
        if (isConnected) return makeAxiosResponse(config, 200, SAMPLE_REPO)
        throw makeAxiosError(config, 404, { error: 'not_found', message: 'Not connected' })
      }
      if (config.method === 'delete') {
        if (denyDisconnect) {
          throw makeAxiosError(config, 403, {
            error: 'forbidden',
            message: 'Insufficient permissions to disconnect repository',
          })
        }
        isConnected = false
        return makeAxiosResponse(config, 204, null)
      }
      throw new Error(`Unexpected method ${config.method}`)
    }) as AxiosAdapter

    renderSection(true)
    await flushUi()

    await act(async () => {
      clickButtonByText(doc, 'Disconnect repository')
    })
    await flushUi()

    const confirmText = doc.body.textContent
    assert.ok(confirmText.includes('Disconnect GitHub repository'))
    assert.ok(confirmText.includes('Historical GitHub issue activity and reference records are retained'))

    // 403 error keeps dialog open and displays normalized message
    await act(async () => {
      submitForm(doc)
    })
    await flushUi()
    assert.ok(doc.body.textContent.includes('Insufficient permissions to disconnect repository'))
    assert.ok(doc.querySelector('[role="dialog"]'))

    // Allow disconnect -> 204 closes dialog and transitions to not-connected state
    denyDisconnect = false
    await act(async () => {
      submitForm(doc)
    })
    await flushUi()
    assert.equal(doc.querySelector('[role="dialog"]'), null)
    assert.ok(doc.body.textContent.includes('No GitHub repository connected'))

    act(() => root.unmount())
  })

  it('displays webhook health, restricts MEMBER from health/retry, and retries failed delivery with confirmation', async () => {
    let healthCalls = 0
    let retryCalls = 0
    let retried = false

    const makeHealthPayload = () => ({
      connected: true,
      totalDeliveries: 3,
      countsByStatus: {
        RECEIVED: retried ? 1 : 0,
        PROCESSING: 0,
        PROCESSED: 2,
        FAILED: retried ? 0 : 1,
      },
      lastReceivedAt: '2026-12-12T10:00:00Z',
      lastProcessedAt: '2026-12-12T09:50:00Z',
      recentFailures: retried
        ? []
        : [
            {
              id: 'deliv-uuid-1',
              githubDeliveryId: 'gh-delivery-fail-1',
              eventType: 'push',
              attempts: 5,
              lastFailedAt: '2026-12-12T10:00:05Z',
              lastError: 'Transient database lock timeout',
              receivedAt: '2026-12-12T10:00:00Z',
            },
          ],
    })

    loaded.apiClient.defaults.adapter = (async (config) => {
      if (config.method === 'get' && config.url?.endsWith('/webhook-health')) {
        healthCalls += 1
        return makeAxiosResponse(config, 200, makeHealthPayload())
      }
      if (config.method === 'get' && config.url?.endsWith('/github')) {
        return makeAxiosResponse(config, 200, SAMPLE_REPO)
      }
      if (config.method === 'post' && config.url?.endsWith('/retry')) {
        retryCalls += 1
        retried = true
        return makeAxiosResponse(config, 200, {
          deliveryId: 'deliv-uuid-1',
          githubDeliveryId: 'gh-delivery-fail-1',
          status: 'RECEIVED',
          previousAttempts: 5,
          retryAuditId: 'audit-1',
          requestedAt: '2026-12-12T10:05:00Z',
        })
      }
      throw new Error(`Unexpected request: ${config.method} ${config.url}`)
    }) as AxiosAdapter

    // MEMBER does not trigger restricted health query or see retry controls
    renderSection(false)
    await flushUi()
    assert.equal(healthCalls, 0)
    assert.ok(doc.body.textContent.includes('available to workspace administrators and maintainers'))
    assert.equal(
      doc.querySelectorAll('button').some((b) => b.textContent.includes('Retry delivery')),
      false,
    )
    act(() => root.unmount())

    // ADMIN sees webhook health, recent failure, and confirms retry
    queryClient.clear()
    root = createRoot(container as unknown as HTMLElement)
    renderSection(true)
    await flushUi()

    assert.equal(healthCalls, 1)
    assert.ok(doc.body.textContent.includes('Webhook Delivery Health'))
    assert.ok(doc.body.textContent.includes('gh-delivery-fail-1'))
    assert.ok(doc.body.textContent.includes('Transient database lock timeout'))

    await act(async () => {
      clickButtonByText(doc, 'Retry delivery')
    })
    await flushUi()

    assert.ok(doc.body.textContent.includes('Retry failed webhook delivery'))
    assert.ok(doc.body.textContent.includes('does not guarantee success'))

    await act(async () => {
      submitForm(doc)
    })
    await flushUi()

    assert.equal(retryCalls, 1)
    assert.equal(healthCalls, 2)
    assert.ok(doc.body.textContent.includes('queued for background processing'))
    assert.ok(doc.body.textContent.includes('No failed webhook deliveries recorded.'))

    act(() => root.unmount())
  })
})

describe('IssueGitHubReferencesSection UI (Phase 16.12C)', () => {
  let doc: ShimDocument
  let container: ShimElement
  let root: Root
  let queryClient: QueryClient

  beforeEach(() => {
    doc = installDomShim()
    container = doc.createElement('div')
    doc.body.appendChild(container)
    root = createRoot(container as unknown as HTMLElement)
    queryClient = new QueryClient({
      defaultOptions: {
        queries: { retry: false },
        mutations: { retry: false },
      },
    })
    loaded.resetApiAuthState()
    loaded.setApiAccessToken('valid-token')
  })

  function renderRefs() {
    act(() => {
      root.render(
        React.createElement(
          QueryClientProvider,
          { client: queryClient },
          React.createElement(loaded.IssueGitHubReferencesSection, {
            workspaceId: 'ws-1',
            projectId: 'proj-1',
            issueId: 'issue-1',
          }),
        ),
      )
    })
  }

  it('shows loading, empty state, and error recovery with Retry', async () => {
    let attempts = 0
    loaded.apiClient.defaults.adapter = (async (config) => {
      attempts += 1
      if (attempts === 1) {
        throw makeAxiosError(config, 403, { error: 'forbidden', message: 'Access denied' })
      }
      return makeAxiosResponse(config, 200, { items: [] })
    }) as AxiosAdapter

    renderRefs()
    assert.ok(doc.body.textContent.includes('Loading GitHub references...'))
    await flushUi()

    assert.ok(doc.body.textContent.includes('Access denied'))
    await act(async () => {
      clickButtonByText(doc, 'Retry')
    })
    await flushUi()

    assert.ok(doc.body.textContent.includes('No GitHub commits or pull requests linked'))
    act(() => root.unmount())
  })

  it('renders commits and pull requests with PR state and safe external links', async () => {
    loaded.apiClient.defaults.adapter = (async (config) =>
      makeAxiosResponse(config, 200, {
        items: [
          {
            id: 'ref-pr',
            referenceType: 'PULL_REQUEST',
            externalId: '42',
            title: 'CORE-15 implement API',
            url: 'https://github.com/devpulse/core-api/pull/42',
            authorLogin: 'dev-alice',
            state: 'merged',
            headSha: 'abc1234',
            createdAt: '2026-12-12T10:00:00Z',
            updatedAt: '2026-12-12T10:05:00Z',
          },
          {
            id: 'ref-commit',
            referenceType: 'COMMIT',
            externalId: '9876543210abcdef',
            title: 'CORE-15 add unit tests',
            url: 'https://github.com/devpulse/core-api/commit/9876543210abcdef',
            authorLogin: 'dev-bob',
            state: 'committed',
            headSha: null,
            createdAt: '2026-12-12T09:50:00Z',
            updatedAt: '2026-12-12T09:50:00Z',
          },
        ],
      })) as AxiosAdapter

    renderRefs()
    await flushUi()

    const text = doc.body.textContent
    assert.ok(text.includes('GitHub References(2)'))
    assert.ok(text.includes('Pull Request'))
    assert.ok(text.includes('#42'))
    assert.ok(text.includes('merged'))
    assert.ok(text.includes('CORE-15 implement API'))
    assert.ok(text.includes('by dev-alice'))
    assert.ok(text.includes('Commit'))
    assert.ok(text.includes('9876543'))
    assert.ok(text.includes('CORE-15 add unit tests'))
    assert.ok(text.includes('by dev-bob'))

    const links = doc.querySelectorAll('a')
    assert.equal(links.length, 2)
    assert.equal(links[0].getAttribute('href'), 'https://github.com/devpulse/core-api/pull/42')
    assert.equal(links[0].getAttribute('target'), '_blank')
    assert.equal(links[0].getAttribute('rel'), 'noopener noreferrer')
    assert.equal(
      links[1].getAttribute('href'),
      'https://github.com/devpulse/core-api/commit/9876543210abcdef',
    )

    act(() => root.unmount())
  })
})
