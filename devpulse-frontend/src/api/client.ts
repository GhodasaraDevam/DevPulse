import axios, { type AxiosError, type InternalAxiosRequestConfig } from 'axios'
import type { AuthResponse } from '@/types/auth'

const apiBaseUrl = import.meta.env?.DEV ? '' : (import.meta.env?.VITE_API_BASE_URL ?? '')

const AUTH_SKIP_REFRESH_PATHS = [
  '/api/v1/auth/refresh',
  '/api/v1/auth/login',
  '/api/v1/auth/register',
  '/api/v1/auth/logout',
]

interface RetryableRequestConfig extends InternalAxiosRequestConfig {
  _retry?: boolean
}

export interface ApiAuthHooks {
  onRefreshSuccess?: (auth: AuthResponse) => void
  onRefreshFailure?: () => void
}

let inMemoryAccessToken: string | null = null
let authHooks: ApiAuthHooks = {}
let inflightRefreshPromise: Promise<AuthResponse> | null = null
let sessionEpoch = 0

export function setApiAccessToken(token: string | null): void {
  sessionEpoch += 1
  inMemoryAccessToken = token
}

export function invalidateApiSession(): void {
  sessionEpoch += 1
  inMemoryAccessToken = null
}

export function getApiAccessToken(): string | null {
  return inMemoryAccessToken
}

export function getApiSessionEpoch(): number {
  return sessionEpoch
}

export function registerApiAuthHooks(hooks: ApiAuthHooks): () => void {
  authHooks = hooks
  return () => {
    if (authHooks === hooks) {
      authHooks = {}
    }
  }
}

export function resetApiAuthState(): void {
  sessionEpoch += 1
  inMemoryAccessToken = null
  inflightRefreshPromise = null
}

function shouldSkipRefresh(url: string | undefined): boolean {
  if (!url) return false
  return AUTH_SKIP_REFRESH_PATHS.some((path) => url.includes(path))
}

/**
 * Primary Axios client for the DevPulse Spring Boot backend API.
 * Uses relative `/api/...` paths in development so requests route through the Vite proxy.
 */
export const apiClient = axios.create({
  baseURL: apiBaseUrl,
  withCredentials: true,
  headers: {
    'Content-Type': 'application/json',
  },
})

/**
 * Shared single-flight refresh used by both startup session restoration and 401 recovery.
 * Tracks `sessionEpoch` so a stale refresh cannot overwrite a newer login or logout.
 */
export async function refreshSession(): Promise<AuthResponse> {
  if (!inflightRefreshPromise) {
    const startEpoch = sessionEpoch
    inflightRefreshPromise = apiClient
      .post<AuthResponse>('/api/v1/auth/refresh')
      .then((response) => {
        const auth = response.data
        if (sessionEpoch !== startEpoch) {
          throw new Error('Session changed while refresh was in flight')
        }
        inMemoryAccessToken = auth.accessToken
        authHooks.onRefreshSuccess?.(auth)
        return auth
      })
      .catch((error: unknown) => {
        if (sessionEpoch === startEpoch) {
          inMemoryAccessToken = null
          authHooks.onRefreshFailure?.()
        }
        throw error
      })
      .finally(() => {
        inflightRefreshPromise = null
      })
  }
  return inflightRefreshPromise
}

apiClient.interceptors.request.use((config) => {
  if (inMemoryAccessToken) {
    config.headers.Authorization = `Bearer ${inMemoryAccessToken}`
  }
  return config
})

apiClient.interceptors.response.use(
  (response) => response,
  async (error: AxiosError) => {
    const originalRequest = error.config as RetryableRequestConfig | undefined

    if (
      !originalRequest ||
      error.response?.status !== 401 ||
      originalRequest._retry ||
      shouldSkipRefresh(originalRequest.url)
    ) {
      return Promise.reject(error)
    }

    originalRequest._retry = true

    try {
      const auth = await refreshSession()
      originalRequest.headers.Authorization = `Bearer ${auth.accessToken}`
      return apiClient(originalRequest)
    } catch (refreshError) {
      return Promise.reject(refreshError)
    }
  },
)
