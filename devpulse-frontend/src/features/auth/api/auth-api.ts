import { apiClient, refreshSession } from '@/api/client'
import type { AuthResponse, AuthUser, LoginRequest, RegisterRequest } from '@/types/auth'

export const authApi = {
  async login(payload: LoginRequest): Promise<AuthResponse> {
    const response = await apiClient.post<AuthResponse>('/api/v1/auth/login', payload)
    return response.data
  },

  async register(payload: RegisterRequest): Promise<AuthResponse> {
    const response = await apiClient.post<AuthResponse>('/api/v1/auth/register', payload)
    return response.data
  },

  async refresh(): Promise<AuthResponse> {
    return refreshSession()
  },

  async logout(): Promise<void> {
    await apiClient.post('/api/v1/auth/logout')
  },

  async me(): Promise<AuthUser> {
    const response = await apiClient.get<AuthUser>('/api/v1/auth/me')
    return response.data
  },
}
