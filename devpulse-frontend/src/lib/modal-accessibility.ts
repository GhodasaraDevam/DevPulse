import { useEffect, useRef, type RefObject } from 'react'

const FOCUSABLE_SELECTOR = [
  'a[href]',
  'area[href]',
  'button:not([disabled])',
  'input:not([disabled]):not([type="hidden"])',
  'select:not([disabled])',
  'textarea:not([disabled])',
  'iframe',
  'object',
  'embed',
  '[contenteditable="true"]',
  '[contenteditable=""]',
  '[tabindex]:not([tabindex="-1"])',
].join(', ')

function isElementHidden(element: HTMLElement, boundary?: HTMLElement | null): boolean {
  let current: HTMLElement | null = element
  while (current) {
    if (current.hasAttribute('hidden') || current.getAttribute('aria-hidden') === 'true') {
      return true
    }
    if (typeof window !== 'undefined' && typeof window.getComputedStyle === 'function') {
      const style = window.getComputedStyle(current)
      if (
        style.display === 'none' ||
        style.visibility === 'hidden' ||
        style.visibility === 'collapse'
      ) {
        return true
      }
    }
    if (boundary && current === boundary) {
      break
    }
    current = current.parentElement
  }
  return false
}

function isElementFocusable(element: HTMLElement, boundary?: HTMLElement | null): boolean {
  if (!element.isConnected) return false
  if (element.hasAttribute('disabled')) return false
  if ('disabled' in element && (element as HTMLButtonElement).disabled) return false
  if (isElementHidden(element, boundary)) return false
  return typeof element.focus === 'function'
}

function getFocusableElements(container: HTMLElement): HTMLElement[] {
  const candidates = Array.from(container.querySelectorAll<HTMLElement>(FOCUSABLE_SELECTOR))
  return candidates.filter((element) => {
    if (element.tabIndex < 0) return false
    return isElementFocusable(element, container)
  })
}

const MAX_RECENT_FOCUSES = 10
const recentFocuses: Array<WeakRef<HTMLElement>> = []
let isFocusTrackerInstalled = false

function recordFocusedElement(element: HTMLElement) {
  for (let i = recentFocuses.length - 1; i >= 0; i -= 1) {
    const existing = recentFocuses[i]?.deref()
    if (!existing || existing === element) {
      recentFocuses.splice(i, 1)
    }
  }
  recentFocuses.push(new WeakRef(element))
  if (recentFocuses.length > MAX_RECENT_FOCUSES) {
    recentFocuses.shift()
  }
}

function ensureFocusTracker() {
  if (isFocusTrackerInstalled) return
  if (typeof document === 'undefined' || typeof document.addEventListener !== 'function') return
  isFocusTrackerInstalled = true
  document.addEventListener(
    'focusin',
    (event) => {
      if (event.target instanceof HTMLElement) {
        recordFocusedElement(event.target)
      }
    },
    true,
  )
}

ensureFocusTracker()

function findRecentFocusOutside(dialogElement: HTMLElement): HTMLElement | null {
  for (let i = recentFocuses.length - 1; i >= 0; i -= 1) {
    const candidate = recentFocuses[i]?.deref()
    if (!candidate) continue
    if (!dialogElement.contains(candidate) && isElementFocusable(candidate)) {
      return candidate
    }
  }
  return null
}

function isTopmostDialog(dialogElement: HTMLElement | null): boolean {
  if (!dialogElement) return false
  const openDialogs = document.querySelectorAll('[role="dialog"]')
  return openDialogs.length > 0 && openDialogs[openDialogs.length - 1] === dialogElement
}

export interface UseModalFocusAndEscapeOptions {
  open: boolean
  containerRef: RefObject<HTMLElement | null>
  onClose: () => void
  returnFocusRef?: RefObject<HTMLElement | null>
}

/**
 * Shared modal accessibility hook for dialogs and modal drawers:
 * captures pre-open focus (with StrictMode-safe recent-focus fallback),
 * moves initial focus inside the container, traps Tab navigation,
 * closes only the topmost open `[role="dialog"]` on Escape, and restores focus on close.
 */
export function useModalFocusAndEscape({
  open,
  containerRef,
  onClose,
  returnFocusRef,
}: UseModalFocusAndEscapeOptions) {
  const previousFocusRef = useRef<HTMLElement | null>(null)
  const onCloseRef = useRef(onClose)

  useEffect(() => {
    onCloseRef.current = onClose
  }, [onClose])

  useEffect(() => {
    if (!open) return

    ensureFocusTracker()
    const containerElement = containerRef.current
    if (!containerElement) return

    const fallbackTriggerOnOpen = returnFocusRef?.current ?? null
    const activeBeforeOpen =
      document.activeElement instanceof HTMLElement ? document.activeElement : null
    if (
      activeBeforeOpen &&
      activeBeforeOpen !== document.body &&
      activeBeforeOpen !== document.documentElement &&
      !containerElement.contains(activeBeforeOpen)
    ) {
      previousFocusRef.current = activeBeforeOpen
    } else {
      const recentOutside = findRecentFocusOutside(containerElement)
      previousFocusRef.current =
        recentOutside ??
        (fallbackTriggerOnOpen && isElementFocusable(fallbackTriggerOnOpen)
          ? fallbackTriggerOnOpen
          : null)
    }

    const currentActive = document.activeElement
    if (
      !currentActive ||
      !containerElement.contains(currentActive) ||
      currentActive === containerElement
    ) {
      const focusable = getFocusableElements(containerElement)
      const firstFocusable = focusable[0]
      if (firstFocusable) {
        firstFocusable.focus()
      } else {
        containerElement.focus()
      }
    }

    return () => {
      const target =
        previousFocusRef.current ??
        (fallbackTriggerOnOpen && isElementFocusable(fallbackTriggerOnOpen)
          ? fallbackTriggerOnOpen
          : null)
      previousFocusRef.current = null
      if (target && isElementFocusable(target)) {
        target.focus()
      }
    }
  }, [open, containerRef, returnFocusRef])

  useEffect(() => {
    if (!open) return

    const handleKeyDown = (event: KeyboardEvent) => {
      const containerElement = containerRef.current
      if (!isTopmostDialog(containerElement) || !containerElement) {
        return
      }

      if (event.key === 'Escape') {
        if (containerElement.querySelector('[role="menu"]')) {
          return
        }
        onCloseRef.current()
        return
      }

      if (event.key !== 'Tab') return

      const focusable = getFocusableElements(containerElement)
      const first = focusable[0]
      const last = focusable[focusable.length - 1]
      if (!first || !last) {
        event.preventDefault()
        if (document.activeElement !== containerElement) {
          containerElement.focus()
        }
        return
      }

      const active = document.activeElement

      if (event.shiftKey) {
        if (active === first || !containerElement.contains(active)) {
          event.preventDefault()
          last.focus()
        }
      } else if (active === last || !containerElement.contains(active)) {
        event.preventDefault()
        first.focus()
      }
    }

    document.addEventListener('keydown', handleKeyDown)
    return () => document.removeEventListener('keydown', handleKeyDown)
  }, [open, containerRef])
}
