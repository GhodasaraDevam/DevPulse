import axios, { type AxiosError, type InternalAxiosRequestConfig } from 'axios'
import { getApiAccessToken, refreshSession } from './client.ts'

const analyticsBaseUrl = import.meta.env?.VITE_ANALYTICS_BASE_URL || '/analytics'

interface RetryableRequestConfig extends InternalAxiosRequestConfig {
  _retry?: boolean
}

/**
 * Axios client for the DevPulse Python FastAPI analytics service.
 * In development, requests to /analytics are proxied to http://localhost:8000 with the prefix stripped.
 * Shares the in-memory access token and single-flight refresh lifecycle with `apiClient`.
 */
export const analyticsClient = axios.create({
  baseURL: analyticsBaseUrl,
  withCredentials: true,
  headers: {
    'Content-Type': 'application/json',
  },
})

analyticsClient.interceptors.request.use((config) => {
  const token = getApiAccessToken()
  if (token) {
    config.headers.Authorization = `Bearer ${token}`
  }
  return config
})

analyticsClient.interceptors.response.use(
  (response) => response,
  async (error: AxiosError) => {
    const originalRequest = error.config as RetryableRequestConfig | undefined

    if (
      !originalRequest ||
      error.response?.status !== 401 ||
      originalRequest._retry
    ) {
      return Promise.reject(error)
    }

    originalRequest._retry = true

    try {
      const auth = await refreshSession()
      originalRequest.headers.Authorization = `Bearer ${auth.accessToken}`
      return analyticsClient(originalRequest)
    } catch (refreshError) {
      return Promise.reject(refreshError)
    }
  },
)
