import { createContext } from 'react'
import type { AuthResponse, AuthUser, LoginRequest, RegisterRequest } from '@/types/auth'

export type AuthStatus = 'initializing' | 'authenticated' | 'unauthenticated'

export interface AuthContextValue {
  status: AuthStatus
  isAuthenticated: boolean
  isInitializing: boolean
  user: AuthUser | null
  accessToken: string | null
  login: (payload: LoginRequest) => Promise<AuthResponse>
  register: (payload: RegisterRequest) => Promise<AuthResponse>
  logout: () => Promise<void>
}

export const AuthContext = createContext<AuthContextValue | null>(null)
