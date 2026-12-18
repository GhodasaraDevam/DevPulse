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
import type { SprintResponse } from '../src/types/sprint.ts'

// Minimal DOM shim for testing React 19 client rendering, dialogs, forms, and React Query in Node.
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
    const index = this.parentNode.childNodes.indexOf(this)
    return index >= 0 ? (this.parentNode.childNodes[index + 1] ?? null) : null
  }

  get previousSibling(): ShimNode | null {
    if (!this.parentNode) return null
    const index = this.parentNode.childNodes.indexOf(this)
    return index > 0 ? (this.parentNode.childNodes[index - 1] ?? null) : null
  }

  get isConnected(): boolean {
    if (this === this.ownerDocument.documentElement || this === this.ownerDocument) return true
    let current: ShimNode | null = this.parentNode
    while (current) {
      if (current === this.ownerDocument.documentElement || current === this.ownerDocument) return true
      current = current.parentNode
    }
    return false
  }

  get textContent(): string {
    return this.childNodes.map((child) => child.textContent).join('')
  }

  set textContent(value: string) {
    for (const child of [...this.childNodes]) child.parentNode = null
    this.childNodes = []
    if (value) this.appendChild(new ShimText(value, this.ownerDocument))
  }

  contains(other: ShimNode | null): boolean {
    let current = other
    while (current) {
      if (current === this) return true
      current = current.parentNode
    }
    return false
  }

  appendChild<T extends ShimNode>(child: T): T {
    return this.insertBefore(child, null)
  }

  insertBefore<T extends ShimNode>(child: T, referenceNode: ShimNode | null): T {
    if (child.nodeType === 11) {
      for (const fragmentChild of [...child.childNodes]) this.insertBefore(fragmentChild, referenceNode)
      return child
    }
    if (child.parentNode) child.parentNode.removeChild(child)
    child.parentNode = this
    if (!referenceNode) {
      this.childNodes.push(child)
    } else {
      const index = this.childNodes.indexOf(referenceNode)
      if (index === -1) this.childNodes.push(child)
      else this.childNodes.splice(index, 0, child)
    }
    return child
  }

  removeChild<T extends ShimNode>(child: T): T {
    const index = this.childNodes.indexOf(child)
    if (index !== -1) {
      this.childNodes.splice(index, 1)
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
  get readOnly(): boolean {
    return this.hasAttribute('readonly')
  }
  set readOnly(v: boolean) {
    if (v) this.setAttribute('readonly', '')
    else this.removeAttribute('readonly')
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
      let current: ShimNode | null = this.parentNode
      while (current) {
        dispatchOn(current)
        current = current.parentNode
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
    let current = this.parentElement
    while (current) {
      if (matchesSimpleSelectorList(current, selector)) return current
      current = current.parentElement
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
  createElement(tagName: string): ShimElement {
    return new ShimElement(tagName, this)
  }
  createElementNS(_ns: string, tagName: string): ShimElement {
    return new ShimElement(tagName, this)
  }
  createTextNode(text: string): ShimText {
    return new ShimText(text, this)
  }
  createComment(text: string): ShimComment {
    return new ShimComment(text, this)
  }
  createDocumentFragment(): ShimDocumentFragment {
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
  querySelectorAll(selector: string): ShimElement[] {
    return this.documentElement.querySelectorAll(selector)
  }
  querySelector(selector: string): ShimElement | null {
    return this.documentElement.querySelector(selector)
  }
  getElementById(id: string): ShimElement | null {
    return this.querySelector(`#${id}`)
  }
}

interface SprintsUiBundle {
  SprintsPage: React.ComponentType
  apiClient: typeof import('../src/api/client.ts').apiClient
  resetApiAuthState: typeof import('../src/api/client.ts').resetApiAuthState
  setApiAccessToken: typeof import('../src/api/client.ts').setApiAccessToken
  setStubWorkspace: (next: {
    role?: 'ADMIN' | 'MAINTAINER' | 'MEMBER'
    projects?: Array<{ id: string; name: string; projectKey: string }>
    projectsLoading?: boolean
    projectsError?: boolean
  }) => void
}

let mod: SprintsUiBundle
let createRootFn: typeof import('react-dom/client').createRoot
let tempDir: string | null = null
let shimDoc: ShimDocument
let container: ShimElement
let root: Root | null = null
let queryClient: QueryClient

async function loadSprintsUiBundle(): Promise<SprintsUiBundle> {
  const cacheRoot = path.join(process.cwd(), 'node_modules/.cache')
  mkdirSync(cacheRoot, { recursive: true })
  tempDir = mkdtempSync(path.join(cacheRoot, 'sprints-ui-test-'))

  const entryFile = path.join(tempDir, 'entry.ts')
  const sprintsPagePath = new URL('../src/features/sprints/sprints-page.tsx', import.meta.url).pathname
  const clientPath = new URL('../src/api/client.ts', import.meta.url).pathname

  writeFileSync(
    entryFile,
    [
      `export { SprintsPage } from ${JSON.stringify(sprintsPagePath)}`,
      `export { apiClient, resetApiAuthState, setApiAccessToken } from ${JSON.stringify(clientPath)}`,
      `export { setStubWorkspace } from 'virtual:stub-workspace'`,
    ].join('\n'),
    'utf8',
  )

  const stubWsStateId = '\0stub-ws-state'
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
        name: 'stub-workspace-and-projects',
        resolveId(source) {
          if (source === 'virtual:stub-workspace') return stubWsStateId
          if (source === '@/features/workspace/hooks/use-active-workspace') return stubActiveWsId
          if (source === '@/features/projects/hooks/use-projects') return stubProjectsId
          if (source === '@/features/workspace/hooks/use-workspaces') return stubWorkspacesId
          return null
        },
        load(id) {
          if (id === stubWsStateId) {
            return `export const state = {
              role: 'ADMIN',
              projects: [{ id: 'proj-1', name: 'Core API', projectKey: 'CORE' }],
              projectsLoading: false,
              projectsError: false,
            }
            export function setStubWorkspace(next) {
              Object.assign(state, {
                role: 'ADMIN',
                projects: [{ id: 'proj-1', name: 'Core API', projectKey: 'CORE' }],
                projectsLoading: false,
                projectsError: false,
              }, next)
            }`
          }
          if (id === stubActiveWsId) {
            return `import { state } from 'virtual:stub-workspace'
            export function useActiveWorkspace() {
              return {
                workspaceId: 'ws-1',
                workspace: {
                  id: 'ws-1',
                  name: 'DevPulse Core',
                  slug: 'devpulse-core',
                  description: 'Engineering workspace',
                  role: state.role,
                  createdAt: '2026-01-01T00:00:00Z',
                  updatedAt: '2026-01-01T00:00:00Z',
                },
                isLoading: false,
                isError: false,
                error: null,
              }
            }`
          }
          if (id === stubProjectsId) {
            return `import { state } from 'virtual:stub-workspace'
            export function useProjectsQuery() {
              return {
                data: { content: state.projects },
                isLoading: state.projectsLoading,
                isFetching: false,
                isError: state.projectsError,
                error: state.projectsError ? new Error('Projects failed') : null,
                refetch: () => Promise.resolve(),
              }
            }`
          }
          if (id === stubWorkspacesId) {
            return `export function useWorkspaceMembersQuery() {
              return { data: [], isLoading: false, isError: false }
            }`
          }
          return null
        },
      },
    ],
  })

  try {
    const { output } = await bundle.generate({ format: 'esm' })
    const outFile = path.join(tempDir, 'sprints-ui-bundle.mjs')
    writeFileSync(outFile, output[0].code, 'utf8')
    return (await import(pathToFileURL(outFile).href)) as SprintsUiBundle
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
  return rootEl
    .querySelectorAll('button')
    .find((btn) => btn.textContent.trim() === label)
}

function setReactInputValue(el: ShimElement, value: string) {
  el._value = value
  const tracker = (el as unknown as { _valueTracker?: { setValue: (v: string) => void } })
    ._valueTracker
  if (tracker) {
    tracker.setValue('__force_change__')
  }
  el.dispatchEvent(new ShimEvent('input', { bubbles: true, cancelable: true }))
  el.dispatchEvent(new ShimEvent('change', { bubbles: true, cancelable: true }))
}

function submitForm(formEl: ShimElement) {
  formEl.dispatchEvent(new ShimEvent('submit', { bubbles: true, cancelable: true }))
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
  // Flush microtasks for React Query async queryFn resolution
  await act(async () => {
    await new Promise((resolve) => setTimeout(resolve, 10))
  })
}

function makeSprint(overrides: Partial<SprintResponse> = {}): SprintResponse {
  return {
    id: 'sprint-1',
    workspaceId: 'ws-1',
    projectId: 'proj-1',
    name: 'Sprint 14',
    goal: 'Ship sprint management UI',
    startDate: '2026-12-01',
    endDate: '2026-12-14',
    status: 'PLANNED',
    issueCount: 3,
    createdAt: '2026-12-01T10:00:00Z',
    updatedAt: '2026-12-01T10:00:00Z',
    ...overrides,
  }
}

describe('SprintsPage & lifecycle UI (Phase 16.9C)', () => {
  let originalAdapter: AxiosAdapter | typeof mod.apiClient.defaults.adapter

  before(async () => {
    installDomGlobals()
    ;({ createRoot: createRootFn } = await import('react-dom/client'))
    mod = await loadSprintsUiBundle()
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
    mod.setStubWorkspace({})
  })

  it('renders sprint list, status filters, empty and filtered-empty states, and error retry state', async () => {
    let failList = false
    const sprints: SprintResponse[] = [
      makeSprint({ id: 'sp-1', name: 'Sprint 14', status: 'PLANNED', issueCount: 2 }),
      makeSprint({ id: 'sp-2', name: 'Sprint 13', status: 'ACTIVE', issueCount: 5 }),
    ]

    mod.apiClient.defaults.adapter = (async (config) => {
      if (failList) {
        throw makeAxiosError(config, 403, { code: 'forbidden', message: 'Insufficient permissions' })
      }
      const status = (config.params as Record<string, string> | undefined)?.status
      const filtered = status ? sprints.filter((s) => s.status === status) : sprints
      return makeAxiosResponse(config, 200, {
        content: filtered,
        page: 0,
        size: 20,
        totalElements: filtered.length,
        totalPages: 1,
        first: true,
        last: true,
      })
    }) as AxiosAdapter

    await renderSprintsPage()
    assert.ok(container.textContent.includes('Sprint 14'))
    assert.ok(container.textContent.includes('Sprint 13'))
    assert.ok(container.textContent.includes('2 issues'))
    assert.ok(container.textContent.includes('5 issues'))

    // Filter to COMPLETED -> filtered-empty state with "Show all sprints"
    const completedBtn = findButtonByText(container, 'Completed')!
    await act(async () => {
      clickElement(completedBtn)
    })
    await act(async () => {
      await new Promise((resolve) => setTimeout(resolve, 10))
    })
    assert.ok(container.textContent.includes('No completed sprints'))
    const resetFilterBtn = findButtonByText(container, 'Show all sprints')!
    await act(async () => {
      clickElement(resetFilterBtn)
    })
    await act(async () => {
      await new Promise((resolve) => setTimeout(resolve, 10))
    })
    assert.ok(container.textContent.includes('Sprint 14'))

    // Error state with Retry button
    failList = true
    queryClient.clear()
    await renderSprintsPage()
    assert.ok(container.textContent.includes('Unable to load sprints'))
    assert.ok(findButtonByText(container, 'Retry'))
  })

  it('hides mutation actions for MEMBER and exposes role-accurate actions for ADMIN/MAINTAINER', async () => {
    const sprints: SprintResponse[] = [
      makeSprint({ id: 'sp-1', name: 'Planned Sprint', status: 'PLANNED' }),
      makeSprint({ id: 'sp-2', name: 'Active Sprint', status: 'ACTIVE' }),
      makeSprint({ id: 'sp-3', name: 'Done Sprint', status: 'COMPLETED' }),
    ]

    mod.apiClient.defaults.adapter = (async (config) => {
      const status = (config.params as Record<string, string> | undefined)?.status
      const filtered = status ? sprints.filter((s) => s.status === status) : sprints
      return makeAxiosResponse(config, 200, {
        content: filtered,
        page: 0,
        size: 20,
        totalElements: filtered.length,
        totalPages: 1,
        first: true,
        last: true,
      })
    }) as AxiosAdapter

    // MEMBER sees sprint data but zero mutation buttons
    mod.setStubWorkspace({ role: 'MEMBER' })
    await renderSprintsPage()
    assert.ok(container.textContent.includes('Planned Sprint'))
    assert.equal(findButtonByText(container, 'Plan sprint'), undefined)
    assert.equal(findButtonByText(container, 'Edit'), undefined)
    assert.equal(findButtonByText(container, 'Start'), undefined)
    assert.equal(findButtonByText(container, 'Complete'), undefined)
    assert.equal(findButtonByText(container, 'Delete'), undefined)

    // ADMIN sees Plan sprint, Edit, Start (disabled since Active Sprint exists), Complete, Delete; no Reopen
    mod.setStubWorkspace({ role: 'ADMIN' })
    await renderSprintsPage()
    assert.ok(findButtonByText(container, 'Plan sprint'))
    assert.equal(container.querySelectorAll('button').filter((b) => b.textContent.trim() === 'Edit').length, 3)
    const startBtn = findButtonByText(container, 'Start')!
    assert.equal(startBtn.disabled, true)
    assert.ok(findButtonByText(container, 'Complete'))
    assert.ok(findButtonByText(container, 'Delete'))
    assert.equal(findButtonByText(container, 'Reopen'), undefined)
  })

  it('validates CreateSprintDialog, prevents duplicate submits, creates sprint, and invalidates list', async () => {
    const sprints: SprintResponse[] = []
    let createRequests = 0

    mod.apiClient.defaults.adapter = (async (config) => {
      if (config.method === 'post') {
        createRequests += 1
        const body = JSON.parse(String(config.data))
        const created = makeSprint({ id: 'sp-new', ...body })
        sprints.push(created)
        return makeAxiosResponse(config, 201, created)
      }
      return makeAxiosResponse(config, 200, {
        content: sprints,
        page: 0,
        size: 20,
        totalElements: sprints.length,
        totalPages: 1,
        first: true,
        last: true,
      })
    }) as AxiosAdapter

    await renderSprintsPage()
    assert.ok(container.textContent.includes('No sprints planned yet'))

    const openBtn = findButtonByText(container, 'Plan sprint')!
    await act(async () => {
      clickElement(openBtn)
    })

    const dialog = shimDoc.querySelector('[role="dialog"]')!
    assert.ok(dialog)
    const form = dialog.querySelector('form')!

    // Submit empty form -> validation errors, no API call
    await act(async () => {
      submitForm(form)
    })
    assert.equal(createRequests, 0)
    assert.ok(dialog.textContent.includes('Sprint name is required'))

    // Fill valid fields and submit
    await act(async () => {
      setReactInputValue(shimDoc.getElementById('create-sprint-name')!, 'Sprint 15')
      setReactInputValue(shimDoc.getElementById('create-sprint-start')!, '2026-12-15')
      setReactInputValue(shimDoc.getElementById('create-sprint-end')!, '2026-12-15')
      setReactInputValue(shimDoc.getElementById('create-sprint-goal')!, 'Same-day release')
    })

    await act(async () => {
      submitForm(form)
    })
    await act(async () => {
      await new Promise((resolve) => setTimeout(resolve, 15))
    })

    assert.equal(createRequests, 1)
    assert.equal(shimDoc.querySelector('[role="dialog"]'), null)
    assert.ok(container.textContent.includes('Sprint 15'))
  })

  it('keeps COMPLETED sprint dates disabled and omits them from PATCH payload in EditSprintDialog', async () => {
    let capturedPatchBody: unknown
    const completedSprint = makeSprint({
      id: 'sp-done',
      name: 'Sprint 10',
      goal: 'Initial goal',
      status: 'COMPLETED',
    })

    mod.apiClient.defaults.adapter = (async (config) => {
      if (config.method === 'patch') {
        capturedPatchBody = JSON.parse(String(config.data))
        return makeAxiosResponse(config, 200, {
          ...completedSprint,
          ...(capturedPatchBody as object),
        })
      }
      return makeAxiosResponse(config, 200, {
        content: config.params && (config.params as Record<string, string>).status === 'ACTIVE'
          ? []
          : [completedSprint],
        page: 0,
        size: 20,
        totalElements: 1,
        totalPages: 1,
        first: true,
        last: true,
      })
    }) as AxiosAdapter

    await renderSprintsPage()
    const editBtn = findButtonByText(container, 'Edit')!
    await act(async () => {
      clickElement(editBtn)
    })

    const dialog = shimDoc.querySelector('[role="dialog"]')!
    const startInput = shimDoc.getElementById('edit-sprint-start')!
    const endInput = shimDoc.getElementById('edit-sprint-end')!
    assert.equal(startInput.disabled, true)
    assert.equal(endInput.disabled, true)

    await act(async () => {
      setReactInputValue(shimDoc.getElementById('edit-sprint-name')!, 'Sprint 10 Updated')
    })
    const form = dialog.querySelector('form')!
    await act(async () => {
      submitForm(form)
    })
    await act(async () => {
      await new Promise((resolve) => setTimeout(resolve, 15))
    })

    assert.deepEqual(capturedPatchBody, { name: 'Sprint 10 Updated' })
  })

  it('surfaces 409 active-sprint conflict on Start and handles Delete confirmation & cancellation', async () => {
    const plannedSprint = makeSprint({ id: 'sp-plan', name: 'Sprint Alpha', status: 'PLANNED' })
    let listRequests = 0
    let deleteRequests = 0

    mod.apiClient.defaults.adapter = (async (config) => {
      if (config.url?.endsWith('/start')) {
        throw makeAxiosError(config, 409, {
          code: 'conflict',
          message: 'Another sprint is already active in this project',
        })
      }
      if (config.method === 'delete') {
        deleteRequests += 1
        return makeAxiosResponse(config, 204, '')
      }
      listRequests += 1
      const isActiveCheck =
        (config.params as Record<string, string> | undefined)?.status === 'ACTIVE'
      return makeAxiosResponse(config, 200, {
        content: isActiveCheck ? [] : [plannedSprint],
        page: 0,
        size: 20,
        totalElements: isActiveCheck ? 0 : 1,
        totalPages: 1,
        first: true,
        last: true,
      })
    }) as AxiosAdapter

    await renderSprintsPage()
    const initialListRequests = listRequests

    // Start triggers 409 -> displays active-sprint conflict message and refreshes list
    const startBtn = findButtonByText(container, 'Start')!
    await act(async () => {
      clickElement(startBtn)
    })
    await act(async () => {
      await new Promise((resolve) => setTimeout(resolve, 50))
    })

    assert.ok(
      container.textContent.includes('Only one sprint can be active per project'),
      `Should surface clear active-sprint conflict message, got: ${container.textContent}`,
    )
    assert.ok(listRequests > initialListRequests, 'Should refresh sprint list after 409')

    // Delete confirmation: cancel does not call DELETE
    const deleteBtn = findButtonByText(container, 'Delete')!
    await act(async () => {
      clickElement(deleteBtn)
    })
    const confirmDialog = shimDoc.querySelector('[role="dialog"]')!
    assert.ok(confirmDialog.textContent.includes('removes its sprint-to-issue associations'))
    assert.ok(confirmDialog.textContent.includes('leaves the underlying issues intact'))

    const cancelBtn = findButtonByText(confirmDialog, 'Cancel')!
    await act(async () => {
      clickElement(cancelBtn)
    })
    assert.equal(deleteRequests, 0)
    assert.equal(shimDoc.querySelector('[role="dialog"]'), null)

    // Re-open, type sprint name, and confirm delete
    await act(async () => {
      clickElement(findButtonByText(container, 'Delete')!)
    })
    const deleteDialog = shimDoc.querySelector('[role="dialog"]')!
    const confirmInput = shimDoc.getElementById('confirm-required-text')!
    await act(async () => {
      setReactInputValue(confirmInput, 'Sprint Alpha')
    })
    await act(async () => {
      submitForm(deleteDialog.querySelector('form')!)
    })
    await act(async () => {
      await new Promise((resolve) => setTimeout(resolve, 15))
    })

    assert.equal(deleteRequests, 1)
    assert.equal(shimDoc.querySelector('[role="dialog"]'), null)
  })
})
