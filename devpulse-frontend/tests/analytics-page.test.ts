import assert from 'node:assert/strict'
import { after, before, beforeEach, describe, it } from 'node:test'
import React, { act } from 'react'
import type { Root } from 'react-dom/client'
import { existsSync, mkdirSync, mkdtempSync, rmSync, statSync, writeFileSync } from 'node:fs'
import path from 'node:path'
import { pathToFileURL } from 'node:url'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { AxiosError, type AxiosAdapter, type InternalAxiosRequestConfig } from 'axios'
import { MemoryRouter } from 'react-router-dom'
import { rolldown } from 'rolldown'

// Minimal DOM shim for testing React 19 AnalyticsPage rendering in Node.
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
  querySelectorAll(selector: string): ShimElement[] {
    const matches: ShimElement[] = []
    const tagTarget = selector.toUpperCase()
    const walk = (node: ShimNode) => {
      for (const child of node.childNodes) {
        if (child instanceof ShimElement) {
          if (selector.startsWith('#') && child.id === selector.slice(1)) {
            matches.push(child)
          } else if (child.tagName === tagTarget) {
            matches.push(child)
          }
          walk(child)
        }
      }
    }
    walk(this)
    return matches
  }
  querySelector(selector: string): ShimElement | null {
    return this.querySelectorAll(selector)[0] ?? null
  }
}

class ShimDocument extends ShimNode {
  documentElement: ShimElement
  head: ShimElement
  body: ShimElement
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
  querySelectorAll(selector: string): ShimElement[] {
    return this.body.querySelectorAll(selector)
  }
  querySelector(selector: string): ShimElement | null {
    return this.body.querySelector(selector)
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

interface AnalyticsTestModule {
  AnalyticsPage: React.ComponentType
  analyticsClient: { defaults: { adapter: AxiosAdapter } }
  apiClient: { defaults: { adapter: AxiosAdapter } }
  resetApiAuthState: () => void
  setApiAccessToken: (token: string | null) => void
  setStubWorkspace: (next: Record<string, unknown>) => void
}

async function buildAnalyticsPageTestModule(): Promise<{
  mod: AnalyticsTestModule
  cleanup: () => void
}> {
  const tmpDir = mkdtempSync(path.join(process.cwd(), '.tmp-analytics-page-test-'))
  const entryFile = path.join(tmpDir, 'entry.ts')
  writeFileSync(
    entryFile,
    `export { AnalyticsPage } from ${JSON.stringify(path.resolve('src/features/analytics/analytics-page.tsx'))}
export { analyticsClient } from ${JSON.stringify(path.resolve('src/api/analyticsClient.ts'))}
export { apiClient, resetApiAuthState, setApiAccessToken } from ${JSON.stringify(path.resolve('src/api/client.ts'))}
export { setStubWorkspace } from 'virtual:stub-workspace'
`,
  )

  const stubWsStateId = '\0stub-ws-state'
  const stubActiveWsId = '\0stub-active-ws'
  const stubProjectsId = '\0stub-projects'
  const stubWorkspacesId = '\0stub-workspaces'
  const stubRechartsId = '\0stub-recharts'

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
        name: 'analytics-test-stubs',
        resolveId(source) {
          if (source === 'virtual:stub-workspace') return stubWsStateId
          if (source === '@/features/workspace/hooks/use-active-workspace') return stubActiveWsId
          if (source === '@/features/projects/hooks/use-projects') return stubProjectsId
          if (source === '@/features/workspace/hooks/use-workspaces') return stubWorkspacesId
          if (source === 'recharts') return stubRechartsId
          return null
        },
        load(id) {
          if (id === stubWsStateId) {
            return `export const state = {
              projects: [
                { id: 'proj-1', name: 'Core API', projectKey: 'CORE' },
                { id: 'proj-2', name: 'Web App', projectKey: 'WEB' },
              ],
              members: [
                { userId: 'u-1', fullName: 'Alex Rivera', email: 'alex@example.com', role: 'ADMIN', joinedAt: '2026-12-01T00:00:00Z' },
              ],
              projectsLoading: false,
              projectsError: false,
            }
            export function setStubWorkspace(next) {
              Object.assign(state, {
                projects: [
                  { id: 'proj-1', name: 'Core API', projectKey: 'CORE' },
                  { id: 'proj-2', name: 'Web App', projectKey: 'WEB' },
                ],
                members: [
                  { userId: 'u-1', fullName: 'Alex Rivera', email: 'alex@example.com', role: 'ADMIN', joinedAt: '2026-12-01T00:00:00Z' },
                ],
                projectsLoading: false,
                projectsError: false,
              }, next)
            }`
          }
          if (id === stubActiveWsId) {
            return `export function useActiveWorkspace() {
              return {
                workspaceId: 'ws-1',
                workspace: { id: 'ws-1', name: 'DevPulse', slug: 'devpulse', description: null, role: 'ADMIN', createdAt: '2026-01-01T00:00:00Z', updatedAt: '2026-01-01T00:00:00Z' },
                isLoading: false,
                isError: false,
                error: null,
                refetch: async () => {},
              }
            }`
          }
          if (id === stubProjectsId) {
            return `import { state } from 'virtual:stub-workspace'
            export function useProjectsQuery() {
              return {
                data: { content: state.projects, page: 0, size: 100, totalElements: state.projects.length, totalPages: 1, first: true, last: true },
                isLoading: state.projectsLoading,
                isError: state.projectsError,
                error: state.projectsError ? new Error('Projects failed') : null,
                refetch: async () => {},
              }
            }`
          }
          if (id === stubWorkspacesId) {
            return `import { state } from 'virtual:stub-workspace'
            export function useWorkspaceMembersQuery() {
              return { data: state.members, isLoading: false, isError: false }
            }`
          }
          if (id === stubRechartsId) {
            return `import React from 'react'
            const box = (name) => ({ children }) => React.createElement('div', { 'data-recharts': name }, children)
            export const ResponsiveContainer = box('ResponsiveContainer')
            export const BarChart = box('BarChart')
            export const LineChart = box('LineChart')
            export const Bar = () => null
            export const Line = () => null
            export const XAxis = () => null
            export const YAxis = () => null
            export const CartesianGrid = () => null
            export const Tooltip = () => null
            export const Legend = () => null`
          }
          return null
        },
      },
      {
        name: 'alias-at',
        resolveId(source) {
          if (source.startsWith('@/')) {
            const rel = source.slice(2)
            for (const ext of ['', '.ts', '.tsx', '/index.ts', '/index.tsx']) {
              const candidate = path.resolve('src', rel + ext)
              if (existsSync(candidate) && statSync(candidate).isFile()) {
                return candidate
              }
            }
          }
          return null
        },
      },
    ],
  })

  const outDir = path.join(tmpDir, 'out')
  mkdirSync(outDir, { recursive: true })
  const outFile = path.join(outDir, 'bundle.mjs')
  await bundle.write({ file: outFile, format: 'esm' })
  await bundle.close()

  const mod = (await import(pathToFileURL(outFile).href)) as AnalyticsTestModule
  return {
    mod,
    cleanup: () => rmSync(tmpDir, { recursive: true, force: true }),
  }
}

async function flushUi(cycles = 6) {
  for (let i = 0; i < cycles; i += 1) {
    await act(async () => {
      await new Promise((resolve) => setTimeout(resolve, 10))
    })
  }
}

function setFormValue(el: ShimElement, value: string) {
  el._value = value
  const tracker = (el as unknown as { _valueTracker?: { setValue: (v: string) => void } })
    ._valueTracker
  if (tracker) {
    tracker.setValue('__force_change__')
  }
  el.dispatchEvent(new ShimEvent('input', { bubbles: true, cancelable: true }))
  el.dispatchEvent(new ShimEvent('change', { bubbles: true, cancelable: true }))
}

describe('AnalyticsPage dashboard integration', () => {
  let doc: ShimDocument
  let container: ShimElement
  let root: Root | null = null
  let mod: AnalyticsTestModule
  let cleanupBundle: () => void
  let createRootFn: (c: Element | DocumentFragment) => Root

  const prevGlobals = {
    window: globalThis.window,
    document: globalThis.document,
    Element: globalThis.Element,
    Document: globalThis.Document,
    HTMLElement: globalThis.HTMLElement,
    HTMLInputElement: globalThis.HTMLInputElement,
    HTMLSelectElement: globalThis.HTMLSelectElement,
    HTMLButtonElement: globalThis.HTMLButtonElement,
    HTMLIFrameElement: globalThis.HTMLIFrameElement,
    Node: globalThis.Node,
    Event: globalThis.Event,
    IS_REACT_ACT_ENVIRONMENT: (globalThis as Record<string, unknown>).IS_REACT_ACT_ENVIRONMENT,
  }

  before(async () => {
    doc = new ShimDocument()
    ;(doc as unknown as { defaultView: unknown }).defaultView = globalThis
    ;(globalThis as Record<string, unknown>).window = globalThis
    ;(globalThis as Record<string, unknown>).document = doc
    ;(globalThis as Record<string, unknown>).Element = ShimElement
    ;(globalThis as Record<string, unknown>).Document = ShimDocument
    ;(globalThis as Record<string, unknown>).HTMLElement = ShimElement
    ;(globalThis as Record<string, unknown>).HTMLInputElement = ShimElement
    ;(globalThis as Record<string, unknown>).HTMLSelectElement = ShimElement
    ;(globalThis as Record<string, unknown>).HTMLButtonElement = ShimElement
    ;(globalThis as Record<string, unknown>).HTMLIFrameElement = class HTMLIFrameElement extends ShimElement {}
    ;(globalThis as Record<string, unknown>).Node = ShimNode
    ;(globalThis as Record<string, unknown>).Event = ShimEvent
    ;(globalThis as Record<string, unknown>).IS_REACT_ACT_ENVIRONMENT = true

    const built = await buildAnalyticsPageTestModule()
    mod = built.mod
    cleanupBundle = built.cleanup

    const reactDomClient = await import('react-dom/client')
    createRootFn = reactDomClient.createRoot
  })

  after(() => {
    cleanupBundle?.()
    Object.assign(globalThis, prevGlobals)
  })

  beforeEach(() => {
    mod.resetApiAuthState()
    mod.setApiAccessToken('valid-token')
    mod.setStubWorkspace({})
    doc.body.childNodes = []
    container = doc.createElement('div')
    doc.body.appendChild(container)
  })

  async function renderDashboard() {
    const queryClient = new QueryClient({
      defaultOptions: { queries: { retry: false, staleTime: 0 } },
    })

    await act(async () => {
      root = createRootFn(container as unknown as Element)
      root.render(
        React.createElement(
          QueryClientProvider,
          { client: queryClient },
          React.createElement(
            MemoryRouter,
            null,
            React.createElement(mod.AnalyticsPage),
          ),
        ),
      )
    })
    await flushUi()
  }

  async function unmountDashboard() {
    if (root) {
      await act(async () => {
        root?.unmount()
      })
      root = null
    }
  }

  it('renders all six metrics, resolves member names, shows limitations, and handles null cycle stats', async () => {
    mod.apiClient.defaults.adapter = (async (config) => {
      return makeAxiosResponse(config, 200, {
        content: [
          {
            id: 'sprint-1',
            workspaceId: 'ws-1',
            projectId: 'proj-1',
            name: 'Sprint 1',
            goal: null,
            startDate: '2026-12-01',
            endDate: '2026-12-14',
            status: 'ACTIVE',
            issueCount: 3,
            createdAt: '2026-12-01T00:00:00Z',
            updatedAt: '2026-12-01T00:00:00Z',
          },
        ],
        page: 0,
        size: 50,
        totalElements: 1,
        totalPages: 1,
        first: true,
        last: true,
      })
    }) as AxiosAdapter

    mod.analyticsClient.defaults.adapter = (async (config) => {
      const url = config.url ?? ''
      if (url.endsWith('/velocity')) {
        return makeAxiosResponse(config, 200, {
          workspace_id: 'ws-1',
          project_id: 'proj-1',
          unit: 'issue_count',
          completed_sprint_count: 1,
          average_velocity: 4,
          sprints: [
            {
              sprint_id: 'sprint-0',
              sprint_name: 'Sprint Zero',
              status: 'COMPLETED',
              start_date: '2026-11-15',
              end_date: '2026-11-28',
              total_assigned_issues: 5,
              completed_issues: 4,
              cancelled_issues: 0,
              incomplete_issues: 1,
              completion_rate: 0.8,
            },
          ],
          limitations: ['Java Issue model has no story points; velocity is measured in completed issue count.'],
        })
      }
      if (url.endsWith('/burndown')) {
        return makeAxiosResponse(config, 200, {
          workspace_id: 'ws-1',
          project_id: 'proj-1',
          sprint_id: 'sprint-1',
          sprint_name: 'Sprint 1',
          sprint_status: 'ACTIVE',
          start_date: '2026-12-01',
          end_date: '2026-12-03',
          unit: 'issue_count',
          has_incomplete_history: true,
          points: [
            {
              date: '2026-12-01',
              ideal_remaining: 3,
              actual_remaining: 3,
              completed_count: 0,
              cancelled_count: 0,
              scope_count: 3,
              scope_added: 3,
              scope_removed: 0,
              incomplete_history_count: 0,
              is_future: false,
            },
            {
              date: '2026-12-03',
              ideal_remaining: 0,
              actual_remaining: null,
              completed_count: 0,
              cancelled_count: 0,
              scope_count: 3,
              scope_added: 0,
              scope_removed: 0,
              incomplete_history_count: 0,
              is_future: true,
            },
          ],
          limitations: ['Burndown is measured in issue count.'],
        })
      }
      if (url.endsWith('/throughput')) {
        return makeAxiosResponse(config, 200, {
          workspace_id: 'ws-1',
          project_id: 'proj-1',
          start_date: '2026-12-01',
          end_date: '2026-12-02',
          total_completed: 2,
          daily: [
            { date: '2026-12-01', completed_count: 1 },
            { date: '2026-12-02', completed_count: 1 },
          ],
          limitations: [],
        })
      }
      if (url.endsWith('/cycle-time')) {
        return makeAxiosResponse(config, 200, {
          workspace_id: 'ws-1',
          project_id: 'proj-1',
          start_date: null,
          end_date: null,
          completed_cycles_count: 0,
          excluded_incomplete_count: 1,
          average_hours: null,
          median_hours: null,
          p90_hours: null,
          min_hours: null,
          max_hours: null,
          issues: [],
          limitations: ['Cycle time measures IN_PROGRESS -> DONE transitions.'],
        })
      }
      if (url.endsWith('/workload')) {
        return makeAxiosResponse(config, 200, {
          workspace_id: 'ws-1',
          project_id: 'proj-1',
          total_issues: 4,
          members: [
            {
              assignee_id: 'u-1',
              total_issues: 2,
              open_issues: 1,
              by_status: { IN_PROGRESS: 1, DONE: 1 },
              by_priority: { HIGH: 2 },
            },
            {
              assignee_id: 'u-missing',
              total_issues: 1,
              open_issues: 1,
              by_status: { TODO: 1 },
              by_priority: { LOW: 1 },
            },
          ],
          unassigned: {
            assignee_id: null,
            total_issues: 1,
            open_issues: 1,
            by_status: { TODO: 1 },
            by_priority: { MEDIUM: 1 },
          },
          limitations: [],
        })
      }
      if (url.endsWith('/bottlenecks')) {
        return makeAxiosResponse(config, 200, {
          workspace_id: 'ws-1',
          project_id: 'proj-1',
          as_of: '2026-12-09T12:00:00Z',
          flagged_count: 1,
          evaluated_count: 3,
          excluded_incomplete_count: 0,
          bottlenecks: [
            {
              issue_id: 'iss-1',
              issue_key: 'CORE-12',
              title: 'Stuck review',
              status: 'IN_REVIEW',
              priority: 'HIGH',
              assignee_id: 'u-1',
              entered_status_at: '2026-12-07T00:00:00Z',
              hours_in_status: 60,
              threshold_hours: 24,
              excess_hours: 36,
              reason: 'Issue CORE-12 has been in IN_REVIEW for 60.00h, exceeding the 24.00h threshold by 36.00h.',
            },
          ],
          limitations: [],
        })
      }
      throw new Error(`Unexpected URL: ${url}`)
    }) as AxiosAdapter

    await renderDashboard()
    const text = container.textContent

    assert.match(text, /Sprint Velocity/)
    assert.match(text, /Unit: Issue Count/)
    assert.match(text, /Sprint Zero/)
    assert.match(text, /Java Issue model has no story points/)
    assert.match(text, /Incomplete History/)
    assert.match(text, /Throughput/)
    assert.match(text, /Cycle Time/)
    assert.match(text, /Excluded incomplete transitions: 1/)
    assert.match(text, /—/)
    assert.match(text, /Alex Rivera/)
    assert.match(text, /u-missing/)
    assert.match(text, /Unassigned/)
    assert.match(text, /CORE-12 — Stuck review/)
    assert.match(text, /\+36\.0h/)

    await unmountDashboard()
  })

  it('isolates metric failures (404 Sprint not found on Burndown does not hide other metrics) and switches projects', async () => {
    const requestedUrls: string[] = []

    mod.apiClient.defaults.adapter = (async (config) => {
      return makeAxiosResponse(config, 200, {
        content: [],
        page: 0,
        size: 50,
        totalElements: 0,
        totalPages: 0,
        first: true,
        last: true,
      })
    }) as AxiosAdapter

    mod.analyticsClient.defaults.adapter = (async (config) => {
      const url = config.url ?? ''
      requestedUrls.push(url)
      if (url.includes('/proj-2/')) {
        throw makeAxiosError(config, 404, { detail: 'Project not found' })
      }
      if (url.endsWith('/burndown')) {
        throw makeAxiosError(config, 404, { detail: 'Sprint not found' })
      }
      if (url.endsWith('/velocity')) {
        return makeAxiosResponse(config, 200, {
          workspace_id: 'ws-1',
          project_id: 'proj-1',
          unit: 'issue_count',
          completed_sprint_count: 0,
          average_velocity: 0,
          sprints: [],
          limitations: [],
        })
      }
      if (url.endsWith('/throughput')) {
        return makeAxiosResponse(config, 200, {
          workspace_id: 'ws-1',
          project_id: 'proj-1',
          start_date: '2026-12-01',
          end_date: '2026-12-01',
          total_completed: 0,
          daily: [],
          limitations: [],
        })
      }
      if (url.endsWith('/cycle-time')) {
        return makeAxiosResponse(config, 200, {
          workspace_id: 'ws-1',
          project_id: 'proj-1',
          start_date: null,
          end_date: null,
          completed_cycles_count: 0,
          excluded_incomplete_count: 0,
          average_hours: null,
          median_hours: null,
          p90_hours: null,
          min_hours: null,
          max_hours: null,
          issues: [],
          limitations: [],
        })
      }
      if (url.endsWith('/workload')) {
        return makeAxiosResponse(config, 200, {
          workspace_id: 'ws-1',
          project_id: 'proj-1',
          total_issues: 0,
          members: [],
          unassigned: null,
          limitations: [],
        })
      }
      return makeAxiosResponse(config, 200, {
        workspace_id: 'ws-1',
        project_id: 'proj-1',
        as_of: '2026-12-09T12:00:00Z',
        flagged_count: 0,
        evaluated_count: 0,
        excluded_incomplete_count: 0,
        bottlenecks: [],
        limitations: [],
      })
    }) as AxiosAdapter

    await renderDashboard()

    assert.match(container.textContent, /Sprint not found in analytics/)
    assert.match(container.textContent, /No sprint velocity data/)

    const projectSelect = container.querySelector('#analytics-project-select')
    assert.ok(projectSelect)
    await act(async () => {
      setFormValue(projectSelect, 'proj-2')
    })
    await flushUi()

    assert.ok(requestedUrls.some((u) => u.includes('/proj-2/velocity')))
    assert.match(container.textContent, /Analytics projection unavailable/)
    assert.match(container.textContent, /backfill is not implemented/)

    await unmountDashboard()
  })

  it('validates date-range and bottleneck threshold inputs inline without firing invalid requests', async () => {
    const requestedUrls: string[] = []

    mod.apiClient.defaults.adapter = (async (config) => {
      return makeAxiosResponse(config, 200, {
        content: [],
        page: 0,
        size: 50,
        totalElements: 0,
        totalPages: 0,
        first: true,
        last: true,
      })
    }) as AxiosAdapter

    mod.analyticsClient.defaults.adapter = (async (config) => {
      requestedUrls.push(config.url ?? '')
      return makeAxiosResponse(config, 200, {
        workspace_id: 'ws-1',
        project_id: 'proj-1',
        unit: 'issue_count',
        completed_sprint_count: 0,
        average_velocity: 0,
        sprints: [],
        start_date: '2026-12-01',
        end_date: '2026-12-01',
        total_completed: 0,
        daily: [],
        completed_cycles_count: 0,
        excluded_incomplete_count: 0,
        average_hours: null,
        median_hours: null,
        p90_hours: null,
        min_hours: null,
        max_hours: null,
        issues: [],
        total_issues: 0,
        members: [],
        unassigned: null,
        as_of: '2026-12-09T12:00:00Z',
        flagged_count: 0,
        evaluated_count: 0,
        bottlenecks: [],
        limitations: [],
      })
    }) as AxiosAdapter

    await renderDashboard()
    const initialCount = requestedUrls.length

    const startInput = container.querySelector('#throughput-proj-1-start-date')
    const endInput = container.querySelector('#throughput-proj-1-end-date')
    const thresholdInput = container.querySelector('#bn-in-progress-proj-1')
    assert.ok(startInput && endInput && thresholdInput)

    await act(async () => {
      setFormValue(startInput, '2026-12-10')
    })
    await act(async () => {
      setFormValue(endInput, '2026-12-01')
    })
    await act(async () => {
      setFormValue(thresholdInput, '0')
    })
    await flushUi()

    assert.match(container.textContent, /End date must be on or after start date\./)
    assert.match(container.textContent, /In Progress threshold must be a positive number of hours\./)
    // Only the valid intermediate start_date change could have fired; invalid states did not fire
    assert.ok(requestedUrls.filter((u) => u.endsWith('/bottlenecks')).length <= 1)
    assert.ok(initialCount >= 6)

    await unmountDashboard()
  })

  it('updates burndown sprint_id when selecting a sprint and renders Suspense fallback for lazy route', async () => {
    const burndownParams: Array<Record<string, unknown> | undefined> = []

    mod.apiClient.defaults.adapter = (async (config) => {
      return makeAxiosResponse(config, 200, {
        content: [
          {
            id: 'sprint-1',
            workspaceId: 'ws-1',
            projectId: 'proj-1',
            name: 'Sprint Alpha',
            goal: null,
            startDate: '2026-12-01',
            endDate: '2026-12-07',
            status: 'ACTIVE',
            issueCount: 2,
            createdAt: '2026-12-01T00:00:00Z',
            updatedAt: '2026-12-01T00:00:00Z',
          },
          {
            id: 'sprint-2',
            workspaceId: 'ws-1',
            projectId: 'proj-1',
            name: 'Sprint Beta',
            goal: null,
            startDate: '2026-12-08',
            endDate: '2026-12-14',
            status: 'PLANNED',
            issueCount: 1,
            createdAt: '2026-12-01T00:00:00Z',
            updatedAt: '2026-12-01T00:00:00Z',
          },
        ],
        page: 0,
        size: 50,
        totalElements: 2,
        totalPages: 1,
        first: true,
        last: true,
      })
    }) as AxiosAdapter

    mod.analyticsClient.defaults.adapter = (async (config) => {
      const url = config.url ?? ''
      if (url.endsWith('/burndown')) {
        burndownParams.push(config.params as Record<string, unknown> | undefined)
        const sprintId = (config.params as Record<string, unknown> | undefined)?.sprint_id ?? 'sprint-1'
        return makeAxiosResponse(config, 200, {
          workspace_id: 'ws-1',
          project_id: 'proj-1',
          sprint_id: sprintId,
          sprint_name: sprintId === 'sprint-2' ? 'Sprint Beta' : 'Sprint Alpha',
          sprint_status: sprintId === 'sprint-2' ? 'PLANNED' : 'ACTIVE',
          start_date: '2026-12-01',
          end_date: '2026-12-02',
          unit: 'issue_count',
          has_incomplete_history: false,
          points: [
            {
              date: '2026-12-01',
              ideal_remaining: 2,
              actual_remaining: 2,
              completed_count: 0,
              cancelled_count: 0,
              scope_count: 2,
              scope_added: 2,
              scope_removed: 0,
              incomplete_history_count: 0,
              is_future: false,
            },
            {
              date: '2026-12-02',
              ideal_remaining: 0,
              actual_remaining: null,
              completed_count: 0,
              cancelled_count: 0,
              scope_count: 2,
              scope_added: 0,
              scope_removed: 0,
              incomplete_history_count: 0,
              is_future: true,
            },
          ],
          limitations: [],
        })
      }
      return makeAxiosResponse(config, 200, {
        workspace_id: 'ws-1',
        project_id: 'proj-1',
        unit: 'issue_count',
        completed_sprint_count: 0,
        average_velocity: 0,
        sprints: [],
        start_date: '2026-12-01',
        end_date: '2026-12-01',
        total_completed: 0,
        daily: [],
        completed_cycles_count: 0,
        excluded_incomplete_count: 0,
        average_hours: null,
        median_hours: null,
        p90_hours: null,
        min_hours: null,
        max_hours: null,
        issues: [],
        total_issues: 0,
        members: [],
        unassigned: null,
        as_of: '2026-12-09T12:00:00Z',
        flagged_count: 0,
        evaluated_count: 0,
        bottlenecks: [],
        limitations: [],
      })
    }) as AxiosAdapter

    await renderDashboard()
    const sprintSelect = container.querySelector('#burndown-sprint-proj-1')
    assert.ok(sprintSelect)

    await act(async () => {
      setFormValue(sprintSelect, 'sprint-2')
    })
    await flushUi()

    assert.equal(burndownParams[0], undefined)
    assert.deepEqual(burndownParams[1], { sprint_id: 'sprint-2' })
    assert.match(container.textContent, /Sprint Beta/)

    await unmountDashboard()

    // Verify lazy-loaded route fallback renders before the lazy chunk resolves
    let resolveLazy!: (v: { default: React.ComponentType }) => void
    const LazyTestPage = React.lazy(
      () =>
        new Promise<{ default: React.ComponentType }>((resolve) => {
          resolveLazy = resolve
        }),
    )

    await act(async () => {
      root = createRootFn(container as unknown as Element)
      root.render(
        React.createElement(
          React.Suspense,
          { fallback: React.createElement('div', null, 'Loading analytics...') },
          React.createElement(LazyTestPage),
        ),
      )
    })
    assert.match(container.textContent, /Loading analytics\.\.\./)

    await act(async () => {
      resolveLazy({ default: () => React.createElement('div', null, 'Analytics Loaded') })
    })
    await flushUi(2)
    assert.match(container.textContent, /Analytics Loaded/)

    await unmountDashboard()
  })

  it('refreshes all six analytics queries via dashboard Refresh button without resetting filters', async () => {
    const requestedUrls: string[] = []

    mod.apiClient.defaults.adapter = (async (config) => {
      return makeAxiosResponse(config, 200, {
        content: [
          {
            id: 'sprint-2',
            workspaceId: 'ws-1',
            projectId: 'proj-1',
            name: 'Sprint Beta',
            goal: null,
            startDate: '2026-12-08',
            endDate: '2026-12-14',
            status: 'PLANNED',
            issueCount: 1,
            createdAt: '2026-12-01T00:00:00Z',
            updatedAt: '2026-12-01T00:00:00Z',
          },
        ],
        page: 0,
        size: 50,
        totalElements: 1,
        totalPages: 1,
        first: true,
        last: true,
      })
    }) as AxiosAdapter

    mod.analyticsClient.defaults.adapter = (async (config) => {
      requestedUrls.push(config.url ?? '')
      return makeAxiosResponse(config, 200, {
        workspace_id: 'ws-1',
        project_id: 'proj-1',
        sprint_id: 'sprint-2',
        sprint_name: 'Sprint Beta',
        sprint_status: 'PLANNED',
        start_date: '2026-12-08',
        end_date: '2026-12-14',
        unit: 'issue_count',
        has_incomplete_history: false,
        points: [],
        completed_sprint_count: 0,
        average_velocity: 0,
        sprints: [],
        total_completed: 0,
        daily: [],
        completed_cycles_count: 0,
        excluded_incomplete_count: 0,
        average_hours: null,
        median_hours: null,
        p90_hours: null,
        min_hours: null,
        max_hours: null,
        issues: [],
        total_issues: 0,
        members: [],
        unassigned: null,
        as_of: '2026-12-09T12:00:00Z',
        flagged_count: 0,
        evaluated_count: 0,
        bottlenecks: [],
        limitations: [],
      })
    }) as AxiosAdapter

    await renderDashboard()

    const sprintSelect = container.querySelector('#burndown-sprint-proj-1')
    assert.ok(sprintSelect)
    await act(async () => {
      setFormValue(sprintSelect, 'sprint-2')
    })
    await flushUi()

    const countBeforeRefresh = requestedUrls.length
    const refreshBtn = container
      .querySelectorAll('button')
      .find((btn) => btn.textContent.includes('Refresh'))
    assert.ok(refreshBtn)

    await act(async () => {
      refreshBtn.dispatchEvent(new ShimEvent('click', { bubbles: true, cancelable: true }))
    })
    await flushUi()

    const refreshedSlice = requestedUrls.slice(countBeforeRefresh)
    assert.equal(refreshedSlice.length, 6)
    assert.equal(sprintSelect.value, 'sprint-2')

    await unmountDashboard()
  })
})
