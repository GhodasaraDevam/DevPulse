import axios from 'axios'
import type { ApiErrorPayload, NormalizedApiError } from '@/types/auth'

const DEFAULT_ERROR_MESSAGE = 'Something went wrong. Please try again.'
const NETWORK_ERROR_MESSAGE = 'Unable to reach the server. Please check your connection and try again.'

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

function extractFieldErrors(details: unknown): Record<string, string> {
  if (!isRecord(details)) {
    return {}
  }

  const fieldErrors: Record<string, string> = {}
  for (const [key, val] of Object.entries(details)) {
    if (typeof val === 'string' && val.trim().length > 0) {
      fieldErrors[key] = val
    }
  }
  return fieldErrors
}

/**
 * Normalizes Axios, backend API, and unexpected errors into a safe, consistent shape
 * without exposing raw stack traces or internal exception details.
 */
export function normalizeApiError(error: unknown): NormalizedApiError {
  if (axios.isAxiosError<ApiErrorPayload>(error)) {
    if (!error.response) {
      return {
        status: null,
        code: 'network_error',
        message: NETWORK_ERROR_MESSAGE,
        fieldErrors: {},
      }
    }

    const { status, data } = error.response
    const payload = isRecord(data) ? data : {}
    const code = typeof payload.error === 'string' ? payload.error : `http_${status}`
    const fieldErrors = extractFieldErrors(payload.details)

    let message = DEFAULT_ERROR_MESSAGE
    if (typeof payload.message === 'string' && payload.message.trim().length > 0) {
      message = payload.message
    } else if (typeof payload.details === 'string' && payload.details.trim().length > 0) {
      message = payload.details
    } else if (status === 401) {
      message = 'Authentication required. Please sign in again.'
    } else if (status === 403) {
      message = 'You do not have permission to perform this action.'
    } else if (status >= 500) {
      message = 'A server error occurred. Please try again later.'
    }

    return {
      status,
      code,
      message,
      fieldErrors,
    }
  }

  if (error instanceof Error && error.message.trim().length > 0) {
    return {
      status: null,
      code: 'unexpected_error',
      message: DEFAULT_ERROR_MESSAGE,
      fieldErrors: {},
    }
  }

  return {
    status: null,
    code: 'unknown_error',
    message: DEFAULT_ERROR_MESSAGE,
    fieldErrors: {},
  }
}
