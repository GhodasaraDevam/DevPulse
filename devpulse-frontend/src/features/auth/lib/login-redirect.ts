const DEFAULT_POST_LOGIN_REDIRECT = '/workspaces'
const DUMMY_ORIGIN = 'http://localhost.invalid'
const AUTH_ROUTES = new Set(['/login', '/register'])

interface LocationLike {
  pathname?: unknown
  search?: unknown
  hash?: unknown
}

function validateInternalTarget(candidate: string, fallback: string): string {
  if (!candidate.startsWith('/')) return fallback
  if (candidate.startsWith('//') || candidate.startsWith('/\\')) return fallback
  if (/[\r\n]/.test(candidate)) return fallback

  try {
    const parsed = new URL(candidate, DUMMY_ORIGIN)
    if (parsed.origin !== DUMMY_ORIGIN) return fallback
    if (AUTH_ROUTES.has(parsed.pathname)) return fallback
    return `${parsed.pathname}${parsed.search}${parsed.hash}`
  } catch {
    return fallback
  }
}

export function resolvePostLoginRedirect(
  state: unknown,
  fallback: string = DEFAULT_POST_LOGIN_REDIRECT,
): string {
  if (!state || typeof state !== 'object' || !('from' in state)) {
    return fallback
  }

  const from = (state as { from?: unknown }).from
  if (typeof from === 'string') {
    return validateInternalTarget(from, fallback)
  }

  if (!from || typeof from !== 'object') {
    return fallback
  }

  const locationFrom = from as LocationLike
  if (typeof locationFrom.pathname !== 'string') {
    return fallback
  }

  const rawSearch = typeof locationFrom.search === 'string' ? locationFrom.search : ''
  const rawHash = typeof locationFrom.hash === 'string' ? locationFrom.hash : ''
  const search = rawSearch && !rawSearch.startsWith('?') ? `?${rawSearch}` : rawSearch
  const hash = rawHash && !rawHash.startsWith('#') ? `#${rawHash}` : rawHash

  return validateInternalTarget(`${locationFrom.pathname}${search}${hash}`, fallback)
}
