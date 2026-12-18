import { fireEvent, render, screen } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { describe, expect, it, vi } from 'vitest'
import { App } from '@/app/App'
import { ErrorBoundary } from '@/components/shared/error-boundary'
import { NotFoundPage } from '@/components/shared/not-found-page'
import { ProtectedRoute } from '@/features/auth/components/protected-route'
import { AuthContext } from '@/features/auth/context/auth-context-value'
import type { AuthContextValue } from '@/features/auth/context/auth-context-value'
import { LoginPage } from '@/features/auth/login-page'

vi.mock('@/features/auth/api/auth-api', async () => {
  const actual = await vi.importActual<typeof import('@/features/auth/api/auth-api')>(
    '@/features/auth/api/auth-api',
  )
  return {
    ...actual,
    refreshSession: vi.fn().mockRejectedValue(new Error('No active session')),
  }
})

function makeAuthContext(overrides?: Partial<AuthContextValue>): AuthContextValue {
  return {
    status: 'unauthenticated',
    user: null,
    accessToken: null,
    isAuthenticated: false,
    isInitializing: false,
    login: vi.fn(),
    register: vi.fn(),
    logout: vi.fn(),
    ...overrides,
  }
}

describe('DevPulse Frontend Smoke & Resilience', () => {
  it('renders App without crashing and shows login when unauthenticated', async () => {
    window.history.pushState({}, '', '/login')
    render(<App />)
    expect(await screen.findByRole('heading', { name: /sign in/i })).toBeInTheDocument()
  })

  it('renders the login route with email, password, and submit button', () => {
    render(
      <AuthContext.Provider value={makeAuthContext()}>
        <MemoryRouter initialEntries={['/login']}>
          <Routes>
            <Route path="/login" element={<LoginPage />} />
          </Routes>
        </MemoryRouter>
      </AuthContext.Provider>,
    )
    expect(screen.getByLabelText(/email/i)).toBeInTheDocument()
    expect(screen.getByLabelText(/password/i)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /sign in/i })).toBeInTheDocument()
  })

  it('redirects unauthenticated users from protected routes to /login', () => {
    render(
      <AuthContext.Provider value={makeAuthContext({ isAuthenticated: false })}>
        <MemoryRouter initialEntries={['/workspaces']}>
          <Routes>
            <Route path="/login" element={<div>Login Gate</div>} />
            <Route element={<ProtectedRoute />}>
              <Route path="/workspaces" element={<div>Workspaces Content</div>} />
            </Route>
          </Routes>
        </MemoryRouter>
      </AuthContext.Provider>,
    )
    expect(screen.getByText('Login Gate')).toBeInTheDocument()
    expect(screen.queryByText('Workspaces Content')).not.toBeInTheDocument()
  })

  it('renders ErrorBoundary fallback without raw stack traces and recovers on retry', () => {
    const consoleSpy = vi.spyOn(console, 'error').mockImplementation(() => {})
    let shouldThrow = true

    function FlakyChild() {
      if (shouldThrow) {
        throw new Error('SECRET_INTERNAL_STACK_DETAIL_DO_NOT_LEAK')
      }
      return <div>Recovered Content</div>
    }

    render(
      <ErrorBoundary>
        <FlakyChild />
      </ErrorBoundary>,
    )

    expect(screen.getByRole('alert')).toBeInTheDocument()
    expect(screen.getByText(/something went wrong/i)).toBeInTheDocument()
    expect(screen.queryByText(/SECRET_INTERNAL_STACK_DETAIL_DO_NOT_LEAK/)).not.toBeInTheDocument()

    shouldThrow = false
    fireEvent.click(screen.getByRole('button', { name: /try again/i }))
    expect(screen.getByText('Recovered Content')).toBeInTheDocument()
    consoleSpy.mockRestore()
  })

  it('renders the not-found page for unknown routes', () => {
    render(
      <MemoryRouter initialEntries={['/does-not-exist']}>
        <Routes>
          <Route path="*" element={<NotFoundPage />} />
        </Routes>
      </MemoryRouter>,
    )
    expect(screen.getByText('Page not found')).toBeInTheDocument()
  })
})
