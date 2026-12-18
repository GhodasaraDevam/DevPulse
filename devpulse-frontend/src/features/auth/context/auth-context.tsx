import { useQueryClient } from '@tanstack/react-query'
import {
  useCallback,
  useEffect,
  useMemo,
  useState,
  type ReactNode,
} from 'react'
import {
  getApiSessionEpoch,
  invalidateApiSession,
  registerApiAuthHooks,
  setApiAccessToken,
} from '@/api/client'
import { authApi } from '@/features/auth/api/auth-api'
import {
  AuthContext,
  type AuthContextValue,
  type AuthStatus,
} from '@/features/auth/context/auth-context-value'
import type { AuthResponse, AuthUser, LoginRequest, RegisterRequest } from '@/types/auth'

export interface AuthProviderProps {
  children: ReactNode
}

export function AuthProvider({ children }: AuthProviderProps) {
  const queryClient = useQueryClient()
  const [status, setStatus] = useState<AuthStatus>('initializing')
  const [user, setUser] = useState<AuthUser | null>(null)
  const [accessToken, setAccessToken] = useState<string | null>(null)

  const syncStateFromAuth = useCallback((auth: AuthResponse) => {
    setAccessToken(auth.accessToken)
    setUser(auth.user)
    setStatus('authenticated')
  }, [])

  const applyExplicitSession = useCallback(
    (auth: AuthResponse) => {
      setApiAccessToken(auth.accessToken)
      syncStateFromAuth(auth)
    },
    [syncStateFromAuth],
  )

  const clearReactState = useCallback(() => {
    setAccessToken(null)
    setUser(null)
    setStatus('unauthenticated')
    queryClient.clear()
  }, [queryClient])

  useEffect(() => {
    return registerApiAuthHooks({
      onRefreshSuccess: syncStateFromAuth,
      onRefreshFailure: clearReactState,
    })
  }, [syncStateFromAuth, clearReactState])

  useEffect(() => {
    let active = true
    const startEpoch = getApiSessionEpoch()

    authApi
      .refresh()
      .then((auth) => {
        if (!active || getApiSessionEpoch() !== startEpoch) return
        syncStateFromAuth(auth)
      })
      .catch(() => {
        if (!active || getApiSessionEpoch() !== startEpoch) return
        clearReactState()
      })

    return () => {
      active = false
    }
  }, [syncStateFromAuth, clearReactState])

  const login = useCallback(
    async (payload: LoginRequest): Promise<AuthResponse> => {
      const auth = await authApi.login(payload)
      applyExplicitSession(auth)
      return auth
    },
    [applyExplicitSession],
  )

  const register = useCallback(
    async (payload: RegisterRequest): Promise<AuthResponse> => {
      const auth = await authApi.register(payload)
      applyExplicitSession(auth)
      return auth
    },
    [applyExplicitSession],
  )

  const logout = useCallback(async (): Promise<void> => {
    invalidateApiSession()
    try {
      await authApi.logout()
    } catch {
      // Clear local session state even if the server logout request fails.
    } finally {
      clearReactState()
    }
  }, [clearReactState])

  const value = useMemo<AuthContextValue>(
    () => ({
      status,
      isAuthenticated: status === 'authenticated',
      isInitializing: status === 'initializing',
      user,
      accessToken,
      login,
      register,
      logout,
    }),
    [status, user, accessToken, login, register, logout],
  )

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>
}
