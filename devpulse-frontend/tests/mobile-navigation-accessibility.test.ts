import assert from 'node:assert/strict'
import { after, before, beforeEach, describe, it } from 'node:test'
import React, { StrictMode, act, useRef, useState } from 'react'
import type { Root } from 'react-dom/client'
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs'
import path from 'node:path'
import { pathToFileURL } from 'node:url'
import { MemoryRouter } from 'react-router-dom'
import { rolldown } from 'rolldown'

// Minimal DOM shim for testing React 19 client rendering, focus management, and keyboard events in Node.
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
    if (this === this.ownerDocument.documentElement || this === this.ownerDocument) {
      return true
    }
    let current: ShimNode | null = this.parentNode
    while (current) {
      if (current === this.ownerDocument.documentElement || current === this.ownerDocument) {
        return true
      }
      current = current.parentNode
    }
    return false
  }

  get textContent(): string {
    return this.childNodes.map((child) => child.textContent).join('')
  }

  set textContent(value: string) {
    for (const child of [...this.childNodes]) {
      child.parentNode = null
    }
    this.childNodes = []
    if (value) {
      this.appendChild(new ShimText(value, this.ownerDocument))
    }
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
      for (const fragmentChild of [...child.childNodes]) {
        this.insertBefore(fragmentChild, referenceNode)
      }
      return child
    }

    if (child.parentNode) {
      child.parentNode.removeChild(child)
    }

    child.parentNode = this
    if (!referenceNode) {
      this.childNodes.push(child)
    } else {
      const index = this.childNodes.indexOf(referenceNode)
      if (index === -1) {
        this.childNodes.push(child)
      } else {
        this.childNodes.splice(index, 0, child)
      }
    }
    return child
  }

  removeChild<T extends ShimNode>(child: T): T {
    const index = this.childNodes.indexOf(child)
    if (index !== -1) {
      this.childNodes.splice(index, 1)
      child.parentNode = null
      if (
        this.ownerDocument.activeElement &&
        child.contains(this.ownerDocument.activeElement)
      ) {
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

  get nodeValue(): string {
    return this.data
  }

  set nodeValue(value: string) {
    this.data = value
  }

  override get textContent(): string {
    return this.data
  }

  override set textContent(value: string) {
    this.data = value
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
    if (this.cancelable) {
      this.defaultPrevented = true
    }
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
  value = ''

  constructor(tagName: string, ownerDocument: ShimDocument) {
    super(1, tagName.toUpperCase(), ownerDocument)
    this.tagName = tagName.toUpperCase()
  }

  get children(): ShimElement[] {
    return this.childNodes.filter((node): node is ShimElement => node instanceof ShimElement)
  }

  get id(): string {
    return this.attributes.get('id') ?? ''
  }

  set id(val: string) {
    this.setAttribute('id', val)
  }

  get className(): string {
    return this.attributes.get('class') ?? ''
  }

  set className(val: string) {
    this.setAttribute('class', val)
  }

  get disabled(): boolean {
    return this.hasAttribute('disabled')
  }

  set disabled(val: boolean) {
    if (val) {
      this.setAttribute('disabled', '')
    } else {
      this.removeAttribute('disabled')
    }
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

  set tabIndex(val: number) {
    this.setAttribute('tabindex', String(val))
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
          for (const listener of [...listeners]) {
            listener(event)
          }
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
    if (!this.isConnected) return
    if (this.disabled) return
    if (this.ownerDocument.activeElement === this) return
    this.ownerDocument.activeElement = this
    this.dispatchEvent(new ShimEvent('focusin', { bubbles: true, cancelable: false }))
  }

  closest(selector: string): ShimElement | null {
    if (matchesSimpleSelectorList(this, selector)) {
      return this
    }
    let current: ShimElement | null = this.parentElement
    while (current) {
      if (matchesSimpleSelectorList(current, selector)) {
        return current
      }
      current = current.parentElement
    }
    return null
  }

  querySelectorAll(selector: string): ShimElement[] {
    const results: ShimElement[] = []
    const walk = (node: ShimNode) => {
      for (const child of node.childNodes) {
        if (child instanceof ShimElement) {
          if (matchesSimpleSelectorList(child, selector)) {
            results.push(child)
          }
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
    if (tagPart.startsWith('#')) {
      return el.id === tagPart.slice(1)
    }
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
      for (const listener of [...listeners]) {
        listener(event)
      }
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

interface SidebarAndDialogModule {
  Sidebar: React.ComponentType<{
    mobileOpen: boolean
    onCloseMobile: () => void
    returnFocusRef?: React.RefObject<HTMLElement | null>
  }>
  Dialog: React.ComponentType<{
    open: boolean
    onOpenChange: (open: boolean) => void
    children: React.ReactNode
    'aria-label'?: string
  }>
  DialogHeader: React.ComponentType<React.HTMLAttributes<HTMLDivElement> & { onClose?: () => void }>
  DialogTitle: React.ComponentType<React.HTMLAttributes<HTMLHeadingElement>>
  DialogContent: React.ComponentType<React.HTMLAttributes<HTMLDivElement>>
}

let loadedMod: SidebarAndDialogModule
let createRootFn: typeof import('react-dom/client').createRoot
let tempDir: string | null = null
let shimDoc: ShimDocument
let container: ShimElement
let root: Root | null = null

async function loadSidebarAndDialogModule(): Promise<SidebarAndDialogModule> {
  const cacheRoot = path.join(process.cwd(), 'node_modules/.cache')
  mkdirSync(cacheRoot, { recursive: true })
  tempDir = mkdtempSync(path.join(cacheRoot, 'mobile-nav-test-'))

  const entryFile = path.join(tempDir, 'entry.ts')
  const sidebarPath = new URL('../src/components/layout/sidebar.tsx', import.meta.url).pathname
  const dialogPath = new URL('../src/components/ui/dialog.tsx', import.meta.url).pathname

  writeFileSync(
    entryFile,
    `export { Sidebar } from ${JSON.stringify(sidebarPath)}\nexport { Dialog, DialogHeader, DialogTitle, DialogContent } from ${JSON.stringify(dialogPath)}\n`,
    'utf8',
  )

  const activeWorkspaceStubId = '\0stub-active-workspace'
  const workspacesStubId = '\0stub-workspaces'

  const bundle = await rolldown({
    input: entryFile,
    external: [
      'react',
      'react/jsx-runtime',
      'react-dom',
      'react-router-dom',
      'lucide-react',
      'clsx',
      'tailwind-merge',
    ],
    plugins: [
      {
        name: 'stub-workspace-hooks',
        resolveId(source) {
          if (source === '@/features/workspace/hooks/use-active-workspace') {
            return activeWorkspaceStubId
          }
          if (source === '@/features/workspace/hooks/use-workspaces') {
            return workspacesStubId
          }
          return null
        },
        load(id) {
          if (id === activeWorkspaceStubId) {
            return `export function useActiveWorkspace() {
              return {
                workspaceId: 'ws-1',
                workspace: { id: 'ws-1', name: 'DevPulse Core', slug: 'devpulse-core', role: 'ADMIN' },
                isLoading: false,
                isError: false,
              }
            }`
          }
          if (id === workspacesStubId) {
            return `export function useWorkspacesQuery() {
              return {
                data: [{ id: 'ws-1', name: 'DevPulse Core', slug: 'devpulse-core', role: 'ADMIN' }],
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
    const outFile = path.join(tempDir, 'bundle.mjs')
    writeFileSync(outFile, output[0].code, 'utf8')
    return (await import(pathToFileURL(outFile).href)) as SidebarAndDialogModule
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
  for (const key of keys) {
    savedGlobals[key] = (globalThis as Record<string, unknown>)[key]
  }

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
    if (value === undefined) {
      delete (globalThis as Record<string, unknown>)[key]
    } else {
      (globalThis as Record<string, unknown>)[key] = value
    }
  }
}

function pressKey(key: string, shiftKey = false): ShimKeyboardEvent {
  const target = shimDoc.activeElement ?? shimDoc.body
  const event = new ShimKeyboardEvent('keydown', { key, shiftKey, bubbles: true, cancelable: true })
  target.dispatchEvent(event)
  return event
}

async function renderElement(element: React.ReactElement) {
  await act(async () => {
    if (!root) {
      root = createRootFn(container as unknown as HTMLElement)
    }
    root.render(element)
  })
}

function clickElement(el: ShimElement) {
  el.dispatchEvent(new ShimEvent('click', { bubbles: true, cancelable: true }))
}

describe('Mobile navigation drawer accessibility remediation (Phase 16.8E1)', () => {
  before(async () => {
    installDomGlobals()
    ;({ createRoot: createRootFn } = await import('react-dom/client'))
    loadedMod = await loadSidebarAndDialogModule()
  })

  after(async () => {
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
  })

  it('closes the mobile drawer on Escape, restores focus to the menu trigger, and leaves no focus inside the closed drawer', async () => {
    const { Sidebar } = loadedMod
    let closeCalls = 0

    function App() {
      const [mobileOpen, setMobileOpen] = useState(false)
      const triggerRef = useRef<HTMLButtonElement>(null)
      return React.createElement(
        MemoryRouter,
        { initialEntries: ['/workspaces/ws-1/overview'] },
        React.createElement(Sidebar, {
          mobileOpen,
          onCloseMobile: () => {
            closeCalls += 1
            setMobileOpen(false)
          },
          returnFocusRef: triggerRef,
        }),
        React.createElement(
          'button',
          {
            id: 'menu-trigger',
            ref: triggerRef,
            type: 'button',
            'aria-label': 'Open navigation menu',
            'aria-expanded': mobileOpen,
            onClick: () => setMobileOpen(true),
          },
          'Menu',
        ),
      )
    }

    await renderElement(React.createElement(StrictMode, null, React.createElement(App)))

    const trigger = shimDoc.getElementById('menu-trigger')!
    trigger.focus()
    assert.equal(shimDoc.activeElement, trigger)

    // Pressing Escape while closed does nothing
    await act(async () => {
      pressKey('Escape')
    })
    assert.equal(closeCalls, 0)
    assert.equal(shimDoc.querySelector('[role="dialog"]'), null)
    assert.equal(shimDoc.activeElement, trigger)

    // Open mobile drawer
    await act(async () => {
      clickElement(trigger)
    })

    const drawer = shimDoc.querySelector('[role="dialog"][aria-label="Navigation menu"]')
    assert.ok(drawer, 'Mobile drawer should mount with role="dialog"')
    assert.equal(drawer.getAttribute('aria-modal'), 'true')
    assert.ok(
      drawer.contains(shimDoc.activeElement),
      'Focus should move inside the open mobile drawer',
    )

    // Press Escape to close drawer
    await act(async () => {
      pressKey('Escape')
    })

    assert.equal(closeCalls, 1)
    assert.equal(shimDoc.querySelector('[role="dialog"]'), null)
    assert.equal(shimDoc.activeElement, trigger, 'Focus should return to the menu trigger')
  })

  it('lets a higher-priority open Dialog retain Escape handling before closing the mobile drawer', async () => {
    const { Sidebar, Dialog, DialogHeader, DialogTitle, DialogContent } = loadedMod

    function App() {
      const [mobileOpen, setMobileOpen] = useState(false)
      const [dialogOpen, setDialogOpen] = useState(false)
      const triggerRef = useRef<HTMLButtonElement>(null)

      return React.createElement(
        MemoryRouter,
        { initialEntries: ['/workspaces/ws-1/overview'] },
        React.createElement(Sidebar, {
          mobileOpen,
          onCloseMobile: () => setMobileOpen(false),
          returnFocusRef: triggerRef,
        }),
        React.createElement(
          'button',
          {
            id: 'menu-trigger',
            ref: triggerRef,
            type: 'button',
            onClick: () => setMobileOpen(true),
          },
          'Menu',
        ),
        React.createElement(
          'button',
          {
            id: 'open-dialog-btn',
            type: 'button',
            onClick: () => setDialogOpen(true),
          },
          'Open Dialog',
        ),
        React.createElement(
          Dialog,
          { open: dialogOpen, onOpenChange: setDialogOpen },
          React.createElement(DialogHeader, null, React.createElement(DialogTitle, null, 'Top Modal')),
          React.createElement(
            DialogContent,
            null,
            React.createElement('button', { id: 'dialog-inner-btn', type: 'button' }, 'Action'),
          ),
        ),
      )
    }

    await renderElement(React.createElement(App))

    const trigger = shimDoc.getElementById('menu-trigger')!
    const openDialogBtn = shimDoc.getElementById('open-dialog-btn')!

    trigger.focus()
    await act(async () => {
      clickElement(trigger)
    })
    assert.ok(shimDoc.querySelector('[role="dialog"][aria-label="Navigation menu"]'))

    // Open higher-priority Dialog while mobile drawer is open
    await act(async () => {
      clickElement(openDialogBtn)
    })

    const dialogs = shimDoc.querySelectorAll('[role="dialog"]')
    assert.equal(dialogs.length, 2)
    assert.equal(shimDoc.activeElement, shimDoc.getElementById('dialog-inner-btn'))

    // First Escape closes only the higher-priority Dialog
    await act(async () => {
      pressKey('Escape')
    })

    const remainingDialogs = shimDoc.querySelectorAll('[role="dialog"]')
    assert.equal(remainingDialogs.length, 1)
    assert.equal(remainingDialogs[0]?.getAttribute('aria-label'), 'Navigation menu')

    // Second Escape closes the mobile drawer and restores focus to the menu trigger
    await act(async () => {
      pressKey('Escape')
    })

    assert.equal(shimDoc.querySelectorAll('[role="dialog"]').length, 0)
    assert.equal(shimDoc.activeElement, trigger)
  })

  it('preserves close-button, navigation link closing, desktop sidebar, and repeated open/close cycles', async () => {
    const { Sidebar } = loadedMod

    function App() {
      const [mobileOpen, setMobileOpen] = useState(false)
      const triggerRef = useRef<HTMLButtonElement>(null)
      return React.createElement(
        MemoryRouter,
        { initialEntries: ['/workspaces/ws-1/overview'] },
        React.createElement(Sidebar, {
          mobileOpen,
          onCloseMobile: () => setMobileOpen(false),
          returnFocusRef: triggerRef,
        }),
        React.createElement(
          'button',
          {
            id: 'menu-trigger',
            ref: triggerRef,
            type: 'button',
            onClick: () => setMobileOpen(true),
          },
          'Menu',
        ),
      )
    }

    await renderElement(React.createElement(App))

    const trigger = shimDoc.getElementById('menu-trigger')!
    // Desktop sidebar is rendered without role="dialog"
    const desktopAside = shimDoc.querySelector('aside')
    assert.ok(desktopAside)
    assert.equal(desktopAside.getAttribute('role'), null)

    // Cycle 1: Open -> Close via close button -> Focus returns to trigger
    trigger.focus()
    await act(async () => {
      clickElement(trigger)
    })
    const drawer = shimDoc.querySelector('[role="dialog"][aria-label="Navigation menu"]')
    assert.ok(drawer)
    const closeBtn = drawer.querySelector('button[aria-label="Close navigation"]')
    assert.ok(closeBtn)
    await act(async () => {
      clickElement(closeBtn)
    })
    assert.equal(shimDoc.querySelector('[role="dialog"]'), null)
    assert.equal(shimDoc.activeElement, trigger)

    // Cycle 2: Open -> Close via navigation link -> Focus returns to trigger
    await act(async () => {
      clickElement(trigger)
    })
    const drawer2 = shimDoc.querySelector('[role="dialog"][aria-label="Navigation menu"]')
    assert.ok(drawer2)
    const projectsLink = drawer2
      .querySelectorAll('a[href]')
      .find((link) => link.getAttribute('href') === '/workspaces/ws-1/projects')
    assert.ok(projectsLink, 'Projects nav link should be rendered in mobile drawer')
    await act(async () => {
      clickElement(projectsLink)
    })
    assert.equal(shimDoc.querySelector('[role="dialog"]'), null)
    assert.equal(shimDoc.activeElement, trigger)

    // Cycle 3: Open -> Close via Escape -> Focus returns to trigger
    await act(async () => {
      clickElement(trigger)
    })
    assert.ok(shimDoc.querySelector('[role="dialog"]'))
    await act(async () => {
      pressKey('Escape')
    })
    assert.equal(shimDoc.querySelector('[role="dialog"]'), null)
    assert.equal(shimDoc.activeElement, trigger)
  })
})
