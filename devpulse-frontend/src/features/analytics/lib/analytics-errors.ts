import axios from 'axios'
import { normalizeApiError } from '../../../lib/api-error.ts'

export type AnalyticsErrorKind =
  | 'unauthorized'
  | 'forbidden'
  | 'not_found'
  | 'validation_error'
  | 'service_unavailable'
  | 'network_error'
  | 'unknown_error'

export interface ClassifiedAnalyticsError {
  kind: AnalyticsErrorKind
  status: number | null
  message: string
  detail: string | null
}

function extractFastApiDetail(data: unknown): string | null {
  if (typeof data !== 'object' || data === null || Array.isArray(data)) {
    return null
  }
  const detail = (data as Record<string, unknown>).detail
  if (typeof detail === 'string' && detail.trim().length > 0) {
    return detail
  }
  return null
}

function resolveAnalyticsErrorKind(status: number | null, code: string): AnalyticsErrorKind {
  switch (status) {
    case 401:
      return 'unauthorized'
    case 403:
      return 'forbidden'
    case 404:
      return 'not_found'
    case 422:
      return 'validation_error'
    case 503:
      return 'service_unavailable'
    case null:
      return code === 'network_error' ? 'network_error' : 'unknown_error'
    default:
      return 'unknown_error'
  }
}

/**
 * Classifies analytics HTTP/network errors while preserving status-specific semantics
 * (e.g., 404 project/sprint missing vs 401 session expired vs 503 dependency unavailable).
 */
export function classifyAnalyticsError(error: unknown): ClassifiedAnalyticsError {
  const normalized = normalizeApiError(error)
  const detail = axios.isAxiosError(error) ? extractFastApiDetail(error.response?.data) : null
  const kind = resolveAnalyticsErrorKind(normalized.status, normalized.code)

  const message =
    detail && normalized.message === 'Something went wrong. Please try again.'
      ? detail
      : normalized.message

  return {
    kind,
    status: normalized.status,
    message,
    detail,
  }
}
