import assert from 'node:assert/strict'
import { after, before, beforeEach, describe, it } from 'node:test'
import React, { act, useState } from 'react'
import type { Root } from 'react-dom/client'
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs'
import path from 'node:path'
import { pathToFileURL } from 'node:url'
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

  // Handle simple tag + attribute / :not() combinations used by dialog.tsx and tests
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

interface DialogModule {
  Dialog: React.ComponentType<{
    open: boolean
    onOpenChange: (open: boolean) => void
    children: React.ReactNode
    'aria-label'?: string
    'aria-labelledby'?: string
  }>
  DialogHeader: React.ComponentType<React.HTMLAttributes<HTMLDivElement> & { onClose?: () => void }>
  DialogTitle: React.ComponentType<React.HTMLAttributes<HTMLHeadingElement>>
  DialogDescription: React.ComponentType<React.HTMLAttributes<HTMLParagraphElement>>
  DialogContent: React.ComponentType<React.HTMLAttributes<HTMLDivElement>>
  DialogFooter: React.ComponentType<React.HTMLAttributes<HTMLDivElement>>
}

let dialogMod: DialogModule
let createRootFn: typeof import('react-dom/client').createRoot
let tempDir: string | null = null
let shimDoc: ShimDocument
let container: ShimElement
let root: Root | null = null

async function loadDialogModule(): Promise<DialogModule> {
  const bundle = await rolldown({
    input: new URL('../src/components/ui/dialog.tsx', import.meta.url).pathname,
    external: ['react', 'react/jsx-runtime', 'react-dom', 'lucide-react', 'clsx', 'tailwind-merge'],
  })
  try {
    const { output } = await bundle.generate({ format: 'esm' })
    const cacheRoot = path.join(process.cwd(), 'node_modules/.cache')
    mkdirSync(cacheRoot, { recursive: true })
    tempDir = mkdtempSync(path.join(cacheRoot, 'dialog-test-'))
    const outFile = path.join(tempDir, 'dialog.mjs')
    writeFileSync(outFile, output[0].code, 'utf8')
    return (await import(pathToFileURL(outFile).href)) as DialogModule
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

function simulateTab(shiftKey = false) {
  const event = pressKey('Tab', shiftKey)
  if (!event.defaultPrevented) {
    // Emulate native browser Tab movement inside the active dialog when not prevented by the trap
    const dialogs = shimDoc.querySelectorAll('[role="dialog"]')
    const activeDialog = dialogs[dialogs.length - 1]
    if (!activeDialog) return
    const focusables = activeDialog
      .querySelectorAll('button, input, select, textarea, a[href], [tabindex]')
      .filter(
        (el) =>
          !el.disabled &&
          !el.hasAttribute('hidden') &&
          el.getAttribute('aria-hidden') !== 'true' &&
          el.style.display !== 'none' &&
          el.tabIndex >= 0,
      )
    const idx = shimDoc.activeElement ? focusables.indexOf(shimDoc.activeElement) : -1
    if (idx !== -1) {
      const next = shiftKey ? focusables[idx - 1] : focusables[idx + 1]
      next?.focus()
    }
  }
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

describe('Dialog accessibility remediation (Phase 16.8B1)', () => {
  before(async () => {
    installDomGlobals()
    ;({ createRoot: createRootFn } = await import('react-dom/client'))
    dialogMod = await loadDialogModule()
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

  it('moves initial focus into the newly opened dialog and handles dialogs with no focusable children', async () => {
    const { Dialog, DialogHeader, DialogTitle, DialogContent } = dialogMod

    function App({ noFocusable }: { noFocusable: boolean }) {
      const [open, setOpen] = useState(false)
      return React.createElement(
        'div',
        null,
        React.createElement(
          'button',
          { id: 'open-btn', type: 'button', onClick: () => setOpen(true) },
          'Open',
        ),
        React.createElement(
          Dialog,
          { open, onOpenChange: setOpen },
          React.createElement(
            DialogHeader,
            null,
            React.createElement(DialogTitle, null, 'Test Dialog'),
          ),
          React.createElement(
            DialogContent,
            null,
            noFocusable
              ? React.createElement('p', null, 'Static content only')
              : React.createElement(
                  'div',
                  null,
                  React.createElement('button', { id: 'first-btn', type: 'button' }, 'First'),
                  React.createElement('button', { id: 'second-btn', type: 'button' }, 'Second'),
                ),
          ),
        ),
      )
    }

    await renderElement(React.createElement(App, { noFocusable: false }))
    const openBtn = shimDoc.getElementById('open-btn')!
    openBtn.focus()
    assert.equal(shimDoc.activeElement, openBtn)

    await act(async () => {
      clickElement(openBtn)
    })

    const firstBtn = shimDoc.getElementById('first-btn')
    assert.equal(shimDoc.activeElement, firstBtn)

    // Re-test with no naturally focusable children: dialog container itself receives focus
    await act(async () => {
      root?.unmount()
    })
    root = null
    await renderElement(React.createElement(App, { noFocusable: true }))
    const openBtn2 = shimDoc.getElementById('open-btn')!
    openBtn2.focus()
    await act(async () => {
      clickElement(openBtn2)
    })

    const dialogEl = shimDoc.querySelector('[role="dialog"]')
    assert.ok(dialogEl)
    assert.equal(shimDoc.activeElement, dialogEl)
    const tabEvent = pressKey('Tab')
    assert.equal(tabEvent.defaultPrevented, true)
    assert.equal(shimDoc.activeElement, dialogEl)
  })

  it('wraps Tab from last to first and Shift+Tab from first to last while ignoring disabled and hidden elements', async () => {
    const { Dialog, DialogHeader, DialogTitle, DialogContent } = dialogMod

    await renderElement(
      React.createElement(
        Dialog,
        { open: true, onOpenChange: () => {} },
        React.createElement(
          DialogHeader,
          null,
          React.createElement(DialogTitle, null, 'Trap Dialog'),
        ),
        React.createElement(
          DialogContent,
          null,
          React.createElement('button', { id: 'disabled-start', disabled: true }, 'Disabled Start'),
          React.createElement('button', { id: 'hidden-start', hidden: true }, 'Hidden Start'),
          React.createElement('button', { id: 'btn-1', type: 'button' }, 'One'),
          React.createElement('button', { id: 'btn-2', type: 'button' }, 'Two'),
          React.createElement('button', { id: 'tab-neg', tabIndex: -1 }, 'Negative TabIndex'),
          React.createElement('button', { id: 'aria-hidden-end', 'aria-hidden': 'true' }, 'Aria Hidden'),
          React.createElement('button', { id: 'disabled-end', disabled: true }, 'Disabled End'),
        ),
      ),
    )

    const btn1 = shimDoc.getElementById('btn-1')!
    const btn2 = shimDoc.getElementById('btn-2')!
    assert.equal(shimDoc.activeElement, btn1)

    // Shift+Tab from first wraps to last enabled visible element (btn-2)
    simulateTab(true)
    assert.equal(shimDoc.activeElement, btn2)

    // Tab from last wraps back to first enabled visible element (btn-1)
    simulateTab(false)
    assert.equal(shimDoc.activeElement, btn1)

    // Tab from first moves to second
    simulateTab(false)
    assert.equal(shimDoc.activeElement, btn2)
  })

  it('restores focus to the trigger when closed and skips restoration when trigger is removed', async () => {
    const { Dialog, DialogHeader, DialogTitle, DialogContent } = dialogMod

    let setOpenExternal: (open: boolean) => void = () => {}
    let setRemoveTriggerExternal: (remove: boolean) => void = () => {}

    function App() {
      const [open, setOpen] = useState(false)
      const [removeTrigger, setRemoveTrigger] = useState(false)
      setOpenExternal = setOpen
      setRemoveTriggerExternal = setRemoveTrigger

      return React.createElement(
        'div',
        null,
        !removeTrigger &&
          React.createElement(
            'button',
            { id: 'trigger-btn', type: 'button', onClick: () => setOpen(true) },
            'Open',
          ),
        React.createElement(
          Dialog,
          { open, onOpenChange: setOpen },
          React.createElement(
            DialogHeader,
            null,
            React.createElement(DialogTitle, null, 'Restore Test'),
          ),
          React.createElement(
            DialogContent,
            null,
            React.createElement('button', { id: 'inside-btn', type: 'button' }, 'Inside'),
          ),
        ),
      )
    }

    await renderElement(React.createElement(App))
    const trigger = shimDoc.getElementById('trigger-btn')!
    trigger.focus()

    await act(async () => {
      setOpenExternal(true)
    })
    assert.equal(shimDoc.activeElement, shimDoc.getElementById('inside-btn'))

    await act(async () => {
      setOpenExternal(false)
    })
    assert.equal(shimDoc.activeElement, trigger)

    // Now open again, remove the trigger from DOM while dialog is open, then close
    await act(async () => {
      setOpenExternal(true)
    })
    await act(async () => {
      setRemoveTriggerExternal(true)
    })
    assert.equal(trigger.isConnected, false)

    await act(async () => {
      setOpenExternal(false)
    })
    assert.notEqual(shimDoc.activeElement, trigger)
  })

  it('contains focus in nested dialogs, restores child focus to parent, and closes only topmost on Escape', async () => {
    const { Dialog, DialogHeader, DialogTitle, DialogContent, DialogFooter } = dialogMod

    function NestedApp() {
      const [parentOpen, setParentOpen] = useState(false)
      const [childOpen, setChildOpen] = useState(false)

      return React.createElement(
        'div',
        null,
        React.createElement(
          'button',
          { id: 'parent-trigger', type: 'button', onClick: () => setParentOpen(true) },
          'Open Parent',
        ),
        React.createElement(
          Dialog,
          { open: parentOpen, onOpenChange: setParentOpen },
          React.createElement(
            DialogHeader,
            null,
            React.createElement(DialogTitle, null, 'Parent Dialog'),
          ),
          React.createElement(
            DialogContent,
            null,
            React.createElement('button', { id: 'parent-first', type: 'button' }, 'Parent First'),
            React.createElement(
              'button',
              { id: 'child-trigger', type: 'button', onClick: () => setChildOpen(true) },
              'Open Child',
            ),
          ),
          childOpen &&
            React.createElement(
              Dialog,
              { open: childOpen, onOpenChange: setChildOpen },
              React.createElement(
                DialogHeader,
                null,
                React.createElement(DialogTitle, null, 'Child Confirm'),
              ),
              React.createElement(
                DialogFooter,
                null,
                React.createElement('button', { id: 'child-cancel', type: 'button' }, 'Cancel'),
                React.createElement('button', { id: 'child-confirm', type: 'button' }, 'Confirm'),
              ),
            ),
        ),
      )
    }

    await renderElement(React.createElement(NestedApp))
    const parentTrigger = shimDoc.getElementById('parent-trigger')!
    parentTrigger.focus()

    // Open parent dialog
    await act(async () => {
      clickElement(parentTrigger)
    })
    assert.equal(shimDoc.activeElement, shimDoc.getElementById('parent-first'))

    // Move to child trigger inside parent and open child dialog
    const childTrigger = shimDoc.getElementById('child-trigger')!
    childTrigger.focus()
    await act(async () => {
      clickElement(childTrigger)
    })

    const childCancel = shimDoc.getElementById('child-cancel')!
    const childConfirm = shimDoc.getElementById('child-confirm')!
    assert.equal(shimDoc.activeElement, childCancel)

    // Tabbing inside child stays inside child (parent focus trap does not interfere)
    simulateTab(false)
    assert.equal(shimDoc.activeElement, childConfirm)
    simulateTab(false)
    assert.equal(shimDoc.activeElement, childCancel)

    // First Escape closes only the child dialog and restores focus to childTrigger in parent
    await act(async () => {
      pressKey('Escape')
    })
    assert.equal(shimDoc.querySelectorAll('[role="dialog"]').length, 1)
    assert.equal(shimDoc.activeElement, childTrigger)

    // Second Escape closes the parent dialog and restores focus to parentTrigger
    await act(async () => {
      pressKey('Escape')
    })
    assert.equal(shimDoc.querySelectorAll('[role="dialog"]').length, 0)
    assert.equal(shimDoc.activeElement, parentTrigger)
  })

  it('assigns unique aria-labelledby IDs for multiple dialogs and provides accessible name without visible title', async () => {
    const { Dialog, DialogHeader, DialogTitle, DialogContent } = dialogMod

    await renderElement(
      React.createElement(
        'div',
        null,
        React.createElement(
          Dialog,
          { open: true, onOpenChange: () => {} },
          React.createElement(
            DialogHeader,
            null,
            React.createElement(DialogTitle, null, 'First Dialog'),
          ),
          React.createElement(DialogContent, null, 'Body 1'),
        ),
        React.createElement(
          Dialog,
          { open: true, onOpenChange: () => {} },
          React.createElement(
            DialogHeader,
            null,
            React.createElement(DialogTitle, null, 'Second Dialog'),
          ),
          React.createElement(DialogContent, null, 'Body 2'),
        ),
        React.createElement(
          Dialog,
          { open: true, onOpenChange: () => {}, 'aria-label': 'Quick preview' },
          React.createElement(DialogContent, null, 'Untitled with aria-label'),
        ),
        React.createElement(
          Dialog,
          { open: true, onOpenChange: () => {} },
          React.createElement(DialogContent, null, 'Untitled fallback'),
        ),
      ),
    )

    const dialogs = shimDoc.querySelectorAll('[role="dialog"]')
    assert.equal(dialogs.length, 4)

    for (const dlg of dialogs) {
      assert.equal(dlg.getAttribute('role'), 'dialog')
      assert.equal(dlg.getAttribute('aria-modal'), 'true')
    }

    const firstId = dialogs[0]?.getAttribute('aria-labelledby')
    const secondId = dialogs[1]?.getAttribute('aria-labelledby')
    assert.ok(firstId)
    assert.ok(secondId)
    assert.notEqual(firstId, secondId)

    const firstHeading = shimDoc.getElementById(firstId!)
    const secondHeading = shimDoc.getElementById(secondId!)
    assert.equal(firstHeading?.textContent, 'First Dialog')
    assert.equal(secondHeading?.textContent, 'Second Dialog')

    // Dialog without visible title using aria-label
    assert.equal(dialogs[2]?.getAttribute('aria-labelledby'), null)
    assert.equal(dialogs[2]?.getAttribute('aria-label'), 'Quick preview')

    // Dialog without visible title or aria-label falls back to non-empty aria-label without visible text
    assert.equal(dialogs[3]?.getAttribute('aria-labelledby'), null)
    assert.equal(dialogs[3]?.getAttribute('aria-label'), 'Dialog')
    assert.equal(dialogs[3]?.textContent, 'Untitled fallback')
  })

  it('restores focus to the trigger even when a child inside the dialog has autoFocus', async () => {
    const { Dialog, DialogHeader, DialogTitle, DialogContent } = dialogMod

    function AutoFocusApp() {
      const [open, setOpen] = useState(false)
      return React.createElement(
        'div',
        null,
        React.createElement(
          'button',
          { id: 'autofocus-trigger', type: 'button', onClick: () => setOpen(true) },
          'Open AutoFocus Dialog',
        ),
        React.createElement(
          Dialog,
          { open, onOpenChange: setOpen },
          React.createElement(
            DialogHeader,
            null,
            React.createElement(DialogTitle, null, 'AutoFocus Dialog'),
          ),
          React.createElement(
            DialogContent,
            null,
            React.createElement('button', { id: 'before-autofocus', type: 'button' }, 'Before'),
            React.createElement('input', { id: 'autofocus-input', autoFocus: true }),
          ),
        ),
      )
    }

    await renderElement(React.createElement(AutoFocusApp))
    const trigger = shimDoc.getElementById('autofocus-trigger')!
    trigger.focus()
    assert.equal(shimDoc.activeElement, trigger)

    await act(async () => {
      clickElement(trigger)
    })
    assert.equal(shimDoc.activeElement, shimDoc.getElementById('autofocus-input'))

    await act(async () => {
      pressKey('Escape')
    })
    assert.equal(shimDoc.querySelectorAll('[role="dialog"]').length, 0)
    assert.equal(shimDoc.activeElement, trigger)
  })

  it('preserves pre-dialog trigger restoration under React.StrictMode with autoFocus and across parent rerenders', async () => {
    const { Dialog, DialogHeader, DialogTitle, DialogContent } = dialogMod

    function LifecycleApp() {
      const [open, setOpen] = useState(false)
      const [tick, setTick] = useState(0)
      return React.createElement(
        'div',
        null,
        React.createElement(
          'button',
          { id: 'strict-trigger', type: 'button', onClick: () => setOpen(true) },
          'Open Strict',
        ),
        React.createElement(
          Dialog,
          { open, onOpenChange: (next) => setOpen(next) },
          React.createElement(
            DialogHeader,
            null,
            React.createElement(DialogTitle, null, `Lifecycle ${tick}`),
          ),
          React.createElement(
            DialogContent,
            null,
            React.createElement('input', { id: 'strict-autofocus', autoFocus: true }),
            React.createElement(
              'button',
              { id: 'rerender-btn', type: 'button', onClick: () => setTick((n) => n + 1) },
              `Rerender (${tick})`,
            ),
          ),
        ),
      )
    }

    await renderElement(React.createElement(React.StrictMode, null, React.createElement(LifecycleApp)))
    const trigger = shimDoc.getElementById('strict-trigger')!
    trigger.focus()
    assert.equal(shimDoc.activeElement, trigger)

    await act(async () => {
      clickElement(trigger)
    })

    const rerenderBtn = shimDoc.getElementById('rerender-btn')!
    rerenderBtn.focus()
    assert.equal(shimDoc.activeElement, rerenderBtn)

    // Parent rerender with inline onOpenChange while open must not reset focus or lose original trigger
    await act(async () => {
      clickElement(rerenderBtn)
    })
    assert.equal(shimDoc.activeElement, rerenderBtn)

    await act(async () => {
      pressKey('Escape')
    })
    assert.equal(shimDoc.querySelectorAll('[role="dialog"]').length, 0)
    assert.equal(shimDoc.activeElement, trigger)
  })
})
