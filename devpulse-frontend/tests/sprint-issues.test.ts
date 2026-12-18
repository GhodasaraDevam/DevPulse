import assert from 'node:assert/strict'
import { after, before, beforeEach, describe, it } from 'node:test'
import React, { act } from 'react'
import type { Root } from 'react-dom/client'
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs'
import path from 'node:path'
import { pathToFileURL } from 'node:url'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { AxiosError, type AxiosAdapter, type InternalAxiosRequestConfig } from 'axios'
import { MemoryRouter } from 'react-router-dom'
import { rolldown } from 'rolldown'
import type { IssueResponse } from '../src/types/issue.ts'
import type { SprintResponse } from '../src/types/sprint.ts'

// Minimal DOM shim for testing React 19 client rendering, dialogs, and React Query in Node.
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
    const i = this.parentNode.childNodes.indexOf(this)
    return i >= 0 ? (this.parentNode.childNodes[i + 1] ?? null) : null
  }
  get previousSibling(): ShimNode | null {
    if (!this.parentNode) return null
    const i = this.parentNode.childNodes.indexOf(this)
    return i > 0 ? (this.parentNode.childNodes[i - 1] ?? null) : null
  }
  get isConnected(): boolean {
    if (this === this.ownerDocument.documentElement || this === this.ownerDocument) return true
    let cur = this.parentNode
    while (cur) {
      if (cur === this.ownerDocument.documentElement || cur === this.ownerDocument) return true
      cur = cur.parentNode
    }
    return false
  }
  get textContent(): string {
    return this.childNodes.map((c) => c.textContent).join('')
  }
  set textContent(v: string) {
    for (const c of [...this.childNodes]) c.parentNode = null
    this.childNodes = []
    if (v) this.appendChild(new ShimText(v, this.ownerDocument))
  }
  contains(other: ShimNode | null): boolean {
    let cur = other
    while (cur) {
      if (cur === this) return true
      cur = cur.parentNode
    }
    return false
  }
  appendChild<T extends ShimNode>(child: T): T {
    return this.insertBefore(child, null)
  }
  insertBefore<T extends ShimNode>(child: T, ref: ShimNode | null): T {
    if (child.nodeType === 11) {
      for (const fc of [...child.childNodes]) this.insertBefore(fc, ref)
      return child
    }
    if (child.parentNode) child.parentNode.removeChild(child)
    child.parentNode = this
    if (!ref) this.childNodes.push(child)
    else {
      const idx = this.childNodes.indexOf(ref)
      if (idx === -1) this.childNodes.push(child)
      else this.childNodes.splice(idx, 0, child)
    }
    return child
  }
  removeChild<T extends ShimNode>(child: T): T {
    const idx = this.childNodes.indexOf(child)
    if (idx !== -1) {
      this.childNodes.splice(idx, 1)
      child.parentNode = null
      if (this.ownerDocument.activeElement && child.contains(this.ownerDocument.activeElement)) {
        this.ownerDocument.activeElement = this.ownerDocument.body
      }
    }
    return child
  }
  replaceChild<T extends ShimNode>(newChild: ShimNode, oldChild: T): T {
    this.insertBefore(newChild, oldChild)
    return this.removeChild(oldChild)
  }
}

class ShimText extends ShimNode {
  data: string
  constructor(data: string, ownerDocument: ShimDocument) {
    super(3, '#text', ownerDocument)
    this.data = data
  }
  get nodeValue() {
    return this.data
  }
  set nodeValue(v: string) {
    this.data = v
  }
  override get textContent() {
    return this.data
  }
  override set textContent(v: string) {
    this.data = v
  }
}

class ShimComment extends ShimNode {
  data: string
  constructor(data: string, ownerDocument: ShimDocument) {
    super(8, '#comment', ownerDocument)
    this.data = data
  }
}

class ShimDocumentFragment extends ShimNode {
  constructor(ownerDocument: ShimDocument) {
    super(11, '#document-fragment', ownerDocument)
  }
}

class ShimEvent {
  type: string
  bubbles: boolean
  cancelable: boolean
  defaultPrevented = false
  target: ShimNode | null = null
  currentTarget: ShimNode | null = null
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

class ShimKeyboardEvent extends ShimEvent {
  key: string
  shiftKey: boolean
  constructor(
    type: string,
    init: { key?: string; shiftKey?: boolean; bubbles?: boolean; cancelable?: boolean } = {},
  ) {
    super(type, { bubbles: init.bubbles ?? true, cancelable: init.cancelable ?? true })
    this.key = init.key ?? ''
    this.shiftKey = Boolean(init.shiftKey)
  }
}

type EventListenerFn = (event: ShimEvent) => void

class ShimElement extends ShimNode {
  tagName: string
  attributes = new Map<string, string>()
  style: Record<string, string> = {}
  listeners = new Map<string, Set<EventListenerFn>>()
  _value = ''

  constructor(tagName: string, ownerDocument: ShimDocument) {
    super(1, tagName.toUpperCase(), ownerDocument)
    this.tagName = tagName.toUpperCase()
  }
  get value(): string {
    return this._value
  }
  set value(v: string) {
    this._value = String(v ?? '')
  }
  get children(): ShimElement[] {
    return this.childNodes.filter((n): n is ShimElement => n instanceof ShimElement)
  }
  get options(): ShimElement[] {
    return this.querySelectorAll('option')
  }
  get selected(): boolean {
    return this.hasAttribute('selected')
  }
  set selected(v: boolean) {
    if (v) this.setAttribute('selected', '')
    else this.removeAttribute('selected')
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
  get disabled(): boolean {
    return this.hasAttribute('disabled')
  }
  set disabled(v: boolean) {
    if (v) this.setAttribute('disabled', '')
    else this.removeAttribute('disabled')
  }
  get type(): string {
    return this.attributes.get('type') ?? (this.tagName === 'BUTTON' ? 'submit' : 'text')
  }
  set type(v: string) {
    this.setAttribute('type', v)
  }
  get tabIndex(): number {
    const attr = this.attributes.get('tabindex')
    if (attr !== undefined) {
      const parsed = Number.parseInt(attr, 10)
      return Number.isNaN(parsed) ? 0 : parsed
    }
    if (
      this.tagName === 'BUTTON' ||
      this.tagName === 'INPUT' ||
      this.tagName === 'SELECT' ||
      this.tagName === 'TEXTAREA' ||
      (this.tagName === 'A' && this.hasAttribute('href'))
    ) {
      return 0
    }
    return -1
  }
  set tabIndex(v: number) {
    this.setAttribute('tabindex', String(v))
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
      let cur = this.parentNode
      while (cur) {
        dispatchOn(cur)
        cur = cur.parentNode
      }
    }
    return !event.defaultPrevented
  }
  focus() {
    if (!this.isConnected || this.disabled) return
    if (this.ownerDocument.activeElement === this) return
    this.ownerDocument.activeElement = this
    this.dispatchEvent(new ShimEvent('focusin', { bubbles: true, cancelable: false }))
  }
  closest(selector: string): ShimElement | null {
    if (matchesSimpleSelectorList(this, selector)) return this
    let cur = this.parentElement
    while (cur) {
      if (matchesSimpleSelectorList(cur, selector)) return cur
      cur = cur.parentElement
    }
    return null
  }
  querySelectorAll(selector: string): ShimElement[] {
    const results: ShimElement[] = []
    const walk = (node: ShimNode) => {
      for (const child of node.childNodes) {
        if (child instanceof ShimElement) {
          if (matchesSimpleSelectorList(child, selector)) results.push(child)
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

function matchesSingleSelector(el: ShimElement, selector: string): boolean {
  const s = selector.trim()
  if (!s) return false
  const notMatches = [...s.matchAll(/:not\(([^)]+)\)/g)].map((m) => m[1] ?? '')
  for (const inner of notMatches) {
    if (matchesSingleSelector(el, inner)) return false
  }
  const base = s.replace(/:not\([^)]+\)/g, '')
  const attrMatches = [...base.matchAll(/\[([^\]=]+)(?:="([^"]*)")?\]/g)]
  for (const match of attrMatches) {
    const attrName = match[1] ?? ''
    const expectedVal = match[2]
    if (!el.hasAttribute(attrName)) return false
    if (expectedVal !== undefined && el.getAttribute(attrName) !== expectedVal) return false
  }
  const tagPart = base.replace(/\[[^\]]+\]/g, '').trim()
  if (tagPart && tagPart !== '*') {
    if (tagPart.startsWith('#')) return el.id === tagPart.slice(1)
    return el.tagName === tagPart.toUpperCase()
  }
  return true
}

function matchesSimpleSelectorList(el: ShimElement, selectorList: string): boolean {
  return selectorList.split(',').some((part) => matchesSingleSelector(el, part))
}

class ShimDocument extends ShimNode {
  documentElement: ShimElement
  body: ShimElement
  activeElement: ShimElement | null = null
  oninput = null
  listeners = new Map<string, Set<EventListenerFn>>()
  constructor() {
    super(9, '#document', null as unknown as ShimDocument)
    this.ownerDocument = this
    this.documentElement = new ShimElement('html', this)
    this.documentElement.parentNode = this
    this.body = new ShimElement('body', this)
    this.documentElement.appendChild(this.body)
    this.activeElement = this.body
  }
  createElement(tagName: string) {
    return new ShimElement(tagName, this)
  }
  createElementNS(_ns: string, tagName: string) {
    return new ShimElement(tagName, this)
  }
  createTextNode(text: string) {
    return new ShimText(text, this)
  }
  createComment(text: string) {
    return new ShimComment(text, this)
  }
  createDocumentFragment() {
    return new ShimDocumentFragment(this)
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
    event.target = event.target ?? this.activeElement ?? this.body
    event.currentTarget = this
    const listeners = this.listeners.get(event.type)
    if (listeners) {
      for (const listener of [...listeners]) listener(event)
    }
    return !event.defaultPrevented
  }
  querySelectorAll(selector: string) {
    return this.documentElement.querySelectorAll(selector)
  }
  querySelector(selector: string) {
    return this.documentElement.querySelector(selector)
  }
  getElementById(id: string) {
    return this.querySelector(`#${id}`)
  }
}

interface SprintIssuesBundle {
  SprintsPage: React.ComponentType
  fetchAllAssignedSprintIssueIds: (workspaceId: string, projectId: string) => Promise<Set<string>>
  apiClient: typeof import('../src/api/client.ts').apiClient
  resetApiAuthState: typeof import('../src/api/client.ts').resetApiAuthState
  setApiAccessToken: typeof import('../src/api/client.ts').setApiAccessToken
}

let mod: SprintIssuesBundle
let createRootFn: typeof import('react-dom/client').createRoot
let tempDir: string | null = null
let shimDoc: ShimDocument
let container: ShimElement
let root: Root | null = null
let queryClient: QueryClient

async function loadBundle(): Promise<SprintIssuesBundle> {
  const cacheRoot = path.join(process.cwd(), 'node_modules/.cache')
  mkdirSync(cacheRoot, { recursive: true })
  tempDir = mkdtempSync(path.join(cacheRoot, 'sprint-issues-test-'))

  const entryFile = path.join(tempDir, 'entry.ts')
  const sprintsPagePath = new URL('../src/features/sprints/sprints-page.tsx', import.meta.url).pathname
  const discoveryPath = new URL(
    '../src/features/sprints/lib/sprint-issue-discovery.ts',
    import.meta.url,
  ).pathname
  const clientPath = new URL('../src/api/client.ts', import.meta.url).pathname

  writeFileSync(
    entryFile,
    [
      `export { SprintsPage } from ${JSON.stringify(sprintsPagePath)}`,
      `export { fetchAllAssignedSprintIssueIds } from ${JSON.stringify(discoveryPath)}`,
      `export { apiClient, resetApiAuthState, setApiAccessToken } from ${JSON.stringify(clientPath)}`,
    ].join('\n'),
    'utf8',
  )

  const stubActiveWsId = '\0stub-active-ws'
  const stubProjectsId = '\0stub-projects'
  const stubWorkspacesId = '\0stub-workspaces'

  const bundle = await rolldown({
    input: entryFile,
    external: [
      'react',
      'react/jsx-runtime',
      'react-dom',
      'react-router-dom',
      '@tanstack/react-query',
      'axios',
      'lucide-react',
      'date-fns',
      'clsx',
      'tailwind-merge',
      'class-variance-authority',
    ],
    plugins: [
      {
        name: 'stub-context-hooks',
        resolveId(source) {
          if (source === '@/features/workspace/hooks/use-active-workspace') return stubActiveWsId
          if (source === '@/features/projects/hooks/use-projects') return stubProjectsId
          if (source === '@/features/workspace/hooks/use-workspaces') return stubWorkspacesId
          return null
        },
        load(id) {
          if (id === stubActiveWsId) {
            return `export function useActiveWorkspace() {
              return {
                workspaceId: 'ws-1',
                workspace: { id: 'ws-1', name: 'DevPulse Core', slug: 'core', description: '', role: 'ADMIN', createdAt: '2026-01-01T00:00:00Z', updatedAt: '2026-01-01T00:00:00Z' },
                isLoading: false, isError: false, error: null,
              }
            }`
          }
          if (id === stubProjectsId) {
            return `export function useProjectsQuery() {
              return {
                data: { content: [{ id: 'proj-1', name: 'Core API', projectKey: 'CORE' }] },
                isLoading: false, isFetching: false, isError: false, error: null, refetch: () => Promise.resolve(),
              }
            }`
          }
          if (id === stubWorkspacesId) {
            return `export function useWorkspaceMembersQuery() {
              return {
                data: [{ userId: 'user-1', fullName: 'Alice Chen', email: 'alice@devpulse.dev', role: 'ADMIN', joinedAt: '2026-01-01T00:00:00Z' }],
                isLoading: false, isError: false,
              }
            }`
          }
          return null
        },
      },
    ],
  })

  try {
    const { output } = await bundle.generate({ format: 'esm' })
    const outFile = path.join(tempDir, 'sprint-issues-bundle.mjs')
    writeFileSync(outFile, output[0].code, 'utf8')
    return (await import(pathToFileURL(outFile).href)) as SprintIssuesBundle
  } finally {
    await bundle.close()
  }
}

const savedGlobals: Record<string, unknown> = {}

function installDomGlobals() {
  const keys = [
    'window',
    'document',
    'HTMLElement',
    'HTMLIFrameElement',
    'HTMLButtonElement',
    'HTMLInputElement',
    'HTMLTextAreaElement',
    'HTMLSelectElement',
    'SVGElement',
    'ShadowRoot',
    'Element',
    'Node',
    'Text',
    'Event',
    'KeyboardEvent',
    'MessageChannel',
    'IS_REACT_ACT_ENVIRONMENT',
  ]
  for (const key of keys) savedGlobals[key] = (globalThis as Record<string, unknown>)[key]

  const NativeMessageChannel = globalThis.MessageChannel
  class UnreffedMessageChannel {
    port1: MessagePort
    port2: MessagePort
    constructor() {
      const ch = new NativeMessageChannel()
      this.port1 = ch.port1
      this.port2 = ch.port2
      ;(this.port1 as unknown as { unref?: () => void }).unref?.()
      ;(this.port2 as unknown as { unref?: () => void }).unref?.()
    }
  }

  shimDoc = new ShimDocument()
  class ShimHTMLIFrameElement extends ShimElement {}
  const shimWindow = {
    document: shimDoc,
    HTMLIFrameElement: ShimHTMLIFrameElement,
    HTMLElement: ShimElement,
    Element: ShimElement,
    Node: ShimNode,
    getComputedStyle: (el: ShimElement) => ({
      display: el.style.display ?? 'block',
      visibility: el.style.visibility ?? 'visible',
    }),
  }
  ;(shimDoc as unknown as { defaultView: typeof shimWindow }).defaultView = shimWindow

  Object.assign(globalThis, {
    window: shimWindow,
    document: shimDoc,
    HTMLElement: ShimElement,
    HTMLIFrameElement: ShimHTMLIFrameElement,
    HTMLButtonElement: ShimElement,
    HTMLInputElement: ShimElement,
    HTMLTextAreaElement: ShimElement,
    HTMLSelectElement: ShimElement,
    SVGElement: ShimElement,
    ShadowRoot: class ShadowRoot {},
    Element: ShimElement,
    Node: ShimNode,
    Text: ShimText,
    Event: ShimEvent,
    KeyboardEvent: ShimKeyboardEvent,
    MessageChannel: UnreffedMessageChannel,
    IS_REACT_ACT_ENVIRONMENT: true,
  })
}

function restoreDomGlobals() {
  for (const [key, value] of Object.entries(savedGlobals)) {
    if (value === undefined) delete (globalThis as Record<string, unknown>)[key]
    else (globalThis as Record<string, unknown>)[key] = value
  }
}

function makeAxiosResponse(config: InternalAxiosRequestConfig, status: number, data: unknown) {
  return { data, status, statusText: String(status), headers: {}, config }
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

function clickElement(el: ShimElement) {
  el.dispatchEvent(new ShimEvent('click', { bubbles: true, cancelable: true }))
}

function findButtonByText(rootEl: ShimElement, label: string): ShimElement | undefined {
  return rootEl.querySelectorAll('button').find((btn) => btn.textContent.trim() === label)
}

function submitForm(formEl: ShimElement) {
  formEl.dispatchEvent(new ShimEvent('submit', { bubbles: true, cancelable: true }))
}

async function flush() {
  await act(async () => {
    await new Promise((resolve) => setTimeout(resolve, 25))
  })
}

async function renderSprintsPage() {
  await act(async () => {
    if (!root) root = createRootFn(container as unknown as HTMLElement)
    root.render(
      React.createElement(
        QueryClientProvider,
        { client: queryClient },
        React.createElement(
          MemoryRouter,
          { initialEntries: ['/workspaces/ws-1/sprints'] },
          React.createElement(mod.SprintsPage),
        ),
      ),
    )
  })
  await flush()
}

function makeSprint(overrides: Partial<SprintResponse> = {}): SprintResponse {
  return {
    id: 'sp-1',
    workspaceId: 'ws-1',
    projectId: 'proj-1',
    name: 'Sprint 14',
    goal: 'Sprint goal',
    startDate: '2026-12-01',
    endDate: '2026-12-14',
    status: 'PLANNED',
    issueCount: 1,
    createdAt: '2026-12-01T10:00:00Z',
    updatedAt: '2026-12-01T10:00:00Z',
    ...overrides,
  }
}

function makeIssue(overrides: Partial<IssueResponse> = {}): IssueResponse {
  return {
    id: 'iss-1',
    workspaceId: 'ws-1',
    projectId: 'proj-1',
    issueKey: 'CORE-1',
    title: 'Implement sprint board',
    description: null,
    issueType: 'FEATURE',
    status: 'TODO',
    priority: 'HIGH',
    reporterId: 'user-1',
    assigneeId: 'user-1',
    dueDate: null,
    labels: [],
    createdAt: '2026-12-01T10:00:00Z',
    updatedAt: '2026-12-01T10:00:00Z',
    ...overrides,
  }
}

describe('Sprint issue management & discovery (Phase 16.9D)', () => {
  let originalAdapter: AxiosAdapter | typeof mod.apiClient.defaults.adapter

  before(async () => {
    installDomGlobals()
    ;({ createRoot: createRootFn } = await import('react-dom/client'))
    mod = await loadBundle()
    originalAdapter = mod.apiClient.defaults.adapter
  })

  after(async () => {
    mod.apiClient.defaults.adapter = originalAdapter
    if (root) {
      await act(async () => {
        root?.unmount()
      })
      root = null
    }
    if (tempDir) {
      rmSync(tempDir, { recursive: true, force: true })
      tempDir = null
    }
    restoreDomGlobals()
  })

  beforeEach(async () => {
    if (root) {
      await act(async () => {
        root?.unmount()
      })
      root = null
    }
    shimDoc.body.childNodes = []
    container = shimDoc.createElement('div')
    shimDoc.body.appendChild(container)
    shimDoc.activeElement = shimDoc.body

    queryClient = new QueryClient({
      defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
    })
    mod.resetApiAuthState()
    mod.apiClient.defaults.adapter = originalAdapter
    mod.setApiAccessToken('valid-token')
  })

  it('discovers all assigned issue IDs across multi-page sprints (including COMPLETED) while skipping empty sprints', async () => {
    const requestedUrls: string[] = []

    mod.apiClient.defaults.adapter = (async (config) => {
      requestedUrls.push(`${config.url}?page=${(config.params as Record<string, unknown>)?.page ?? 0}`)
      if (config.url === '/api/v1/workspaces/ws-1/projects/proj-1/sprints') {
        const page = Number((config.params as Record<string, unknown>)?.page ?? 0)
        if (page === 0) {
          return makeAxiosResponse(config, 200, {
            content: [
              makeSprint({ id: 'sp-active', status: 'ACTIVE', issueCount: 1 }),
              makeSprint({ id: 'sp-empty', status: 'PLANNED', issueCount: 0 }),
            ],
            page: 0,
            size: 100,
            totalElements: 3,
            totalPages: 2,
            first: true,
            last: false,
          })
        }
        return makeAxiosResponse(config, 200, {
          content: [makeSprint({ id: 'sp-done', status: 'COMPLETED', issueCount: 1 })],
          page: 1,
          size: 100,
          totalElements: 3,
          totalPages: 2,
          first: false,
          last: true,
        })
      }
      if (config.url === '/api/v1/workspaces/ws-1/projects/proj-1/sprints/sp-active/issues') {
        return makeAxiosResponse(config, 200, {
          content: [makeIssue({ id: 'iss-active' })],
          page: 0,
          size: 100,
          totalElements: 1,
          totalPages: 1,
          first: true,
          last: true,
        })
      }
      if (config.url === '/api/v1/workspaces/ws-1/projects/proj-1/sprints/sp-done/issues') {
        return makeAxiosResponse(config, 200, {
          content: [makeIssue({ id: 'iss-done' })],
          page: 0,
          size: 100,
          totalElements: 1,
          totalPages: 1,
          first: true,
          last: true,
        })
      }
      throw new Error(`Unexpected URL: ${config.url}`)
    }) as AxiosAdapter

    const assigned = await mod.fetchAllAssignedSprintIssueIds('ws-1', 'proj-1')
    assert.deepEqual([...assigned].sort(), ['iss-active', 'iss-done'])
    assert.ok(!requestedUrls.some((u) => u.includes('sp-empty')), 'Empty sprint should be skipped')
  })

  it('lists assigned sprint issues, adds an unassigned issue, handles 409 conflicts, and removes with confirmation', async () => {
    const sprint1 = makeSprint({ id: 'sp-1', name: 'Sprint 14', status: 'PLANNED', issueCount: 1 })
    const sprintDone = makeSprint({ id: 'sp-done', name: 'Sprint 12', status: 'COMPLETED', issueCount: 1 })

    const assignedInSp1: IssueResponse[] = [
      makeIssue({ id: 'iss-1', issueKey: 'CORE-1', title: 'Assigned to Sprint 14' }),
    ]
    const assignedInDone: IssueResponse[] = [
      makeIssue({ id: 'iss-2', issueKey: 'CORE-2', title: 'Stuck in Completed Sprint' }),
    ]
    const unassignedIssue = makeIssue({
      id: 'iss-3',
      issueKey: 'CORE-3',
      title: 'Backlog Candidate',
      status: 'BACKLOG',
      assigneeId: null,
    })

    let conflictOnAdd = false
    let removeRequests = 0

    mod.apiClient.defaults.adapter = (async (config) => {
      const url = config.url ?? ''
      const params = (config.params ?? {}) as Record<string, unknown>

      if (url === '/api/v1/workspaces/ws-1/projects/proj-1/sprints') {
        if (params.status === 'ACTIVE') {
          return makeAxiosResponse(config, 200, {
            content: [],
            page: 0,
            size: 1,
            totalElements: 0,
            totalPages: 0,
            first: true,
            last: true,
          })
        }
        return makeAxiosResponse(config, 200, {
          content: [
            { ...sprint1, issueCount: assignedInSp1.length },
            { ...sprintDone, issueCount: assignedInDone.length },
          ],
          page: 0,
          size: 20,
          totalElements: 2,
          totalPages: 1,
          first: true,
          last: true,
        })
      }

      if (url === '/api/v1/workspaces/ws-1/projects/proj-1/sprints/sp-1/issues' && config.method === 'get') {
        return makeAxiosResponse(config, 200, {
          content: assignedInSp1,
          page: 0,
          size: 10,
          totalElements: assignedInSp1.length,
          totalPages: 1,
          first: true,
          last: true,
        })
      }

      if (url === '/api/v1/workspaces/ws-1/projects/proj-1/sprints/sp-done/issues' && config.method === 'get') {
        return makeAxiosResponse(config, 200, {
          content: assignedInDone,
          page: 0,
          size: 10,
          totalElements: assignedInDone.length,
          totalPages: 1,
          first: true,
          last: true,
        })
      }

      if (url === '/api/v1/workspaces/ws-1/projects/proj-1/issues') {
        return makeAxiosResponse(config, 200, {
          content: [...assignedInSp1, ...assignedInDone, unassignedIssue],
          page: 0,
          size: 20,
          totalElements: 3,
          totalPages: 1,
          first: true,
          last: true,
        })
      }

      if (url === '/api/v1/workspaces/ws-1/projects/proj-1/sprints/sp-1/issues/iss-3' && config.method === 'post') {
        if (conflictOnAdd) {
          throw makeAxiosError(config, 409, {
            code: 'conflict',
            message: 'Issue is already assigned to a sprint',
          })
        }
        assignedInSp1.push(unassignedIssue)
        return makeAxiosResponse(config, 201, '')
      }

      if (url === '/api/v1/workspaces/ws-1/projects/proj-1/sprints/sp-1/issues/iss-1' && config.method === 'delete') {
        removeRequests += 1
        assignedInSp1.splice(0, 1)
        return makeAxiosResponse(config, 204, '')
      }

      throw new Error(`Unhandled request: ${config.method} ${url}`)
    }) as AxiosAdapter

    await renderSprintsPage()

    // Expand Sprint 14 Issues section
    const issuesBtn = findButtonByText(container, 'Issues')!
    await act(async () => {
      clickElement(issuesBtn)
    })
    await flush()

    assert.ok(container.textContent.includes('CORE-1'))
    assert.ok(container.textContent.includes('Assigned to Sprint 14'))
    assert.ok(container.textContent.includes('Alice Chen'))

    // Open Add issue dialog: only CORE-3 (unassigned) should appear; CORE-1 and CORE-2 (in COMPLETED sprint) must be filtered out
    const addIssueBtn = findButtonByText(container, 'Add issue')!
    await act(async () => {
      clickElement(addIssueBtn)
    })
    await flush()

    const addDialog = shimDoc.querySelector('[role="dialog"]')!
    assert.ok(addDialog.textContent.includes('CORE-3'))
    assert.ok(!addDialog.textContent.includes('CORE-1'))
    assert.ok(!addDialog.textContent.includes('CORE-2'))

    // Test 409 conflict on Add
    conflictOnAdd = true
    const addRowBtn = findButtonByText(addDialog, 'Add')!
    await act(async () => {
      clickElement(addRowBtn)
    })
    await flush()
    assert.ok(addDialog.textContent.includes('Issue is already assigned to a sprint'))

    // Now succeed on Add
    conflictOnAdd = false
    await act(async () => {
      clickElement(findButtonByText(addDialog, 'Add')!)
    })
    await flush()

    // Close Add dialog
    await act(async () => {
      clickElement(findButtonByText(addDialog, 'Done')!)
    })
    await flush()
    assert.ok(container.textContent.includes('CORE-3'))

    // Remove CORE-1: cancel first, then confirm
    const removeButtons = container
      .querySelectorAll('button')
      .filter((b) => b.textContent.trim() === 'Remove')
    await act(async () => {
      clickElement(removeButtons[0]!)
    })
    const confirmDialog = shimDoc.querySelector('[role="dialog"]')!
    assert.ok(confirmDialog.textContent.includes('issue itself and its current status remain intact'))

    await act(async () => {
      clickElement(findButtonByText(confirmDialog, 'Cancel')!)
    })
    assert.equal(removeRequests, 0)

    await act(async () => {
      clickElement(
        container.querySelectorAll('button').filter((b) => b.textContent.trim() === 'Remove')[0]!,
      )
    })
    const confirmDialog2 = shimDoc.querySelector('[role="dialog"]')!
    await act(async () => {
      submitForm(confirmDialog2.querySelector('form')!)
    })
    await flush()

    assert.equal(removeRequests, 1)
    assert.ok(!container.textContent.includes('Assigned to Sprint 14'))
  })
})
