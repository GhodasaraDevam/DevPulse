import { Component, type ErrorInfo, type ReactNode } from 'react'
import { useNavigate, useRouteError } from 'react-router-dom'
import { Button } from '@/components/ui/button'

interface ErrorBoundaryProps {
  children: ReactNode
  onReset?: () => void
}

interface ErrorBoundaryState {
  hasError: boolean
}

/**
 * React ErrorBoundary that catches unexpected render/lifecycle errors without
 * exposing raw stack traces in production or destroying the authenticated session.
 */
export class ErrorBoundary extends Component<ErrorBoundaryProps, ErrorBoundaryState> {
  state: ErrorBoundaryState = { hasError: false }

  static getDerivedStateFromError(): ErrorBoundaryState {
    return { hasError: true }
  }

  componentDidCatch(error: Error, info: ErrorInfo): void {
    console.error('Unhandled UI error caught by ErrorBoundary:', error, info.componentStack)
  }

  private handleReset = (): void => {
    this.setState({ hasError: false })
    this.props.onReset?.()
  }

  render(): ReactNode {
    if (this.state.hasError) {
      return (
        <div
          role="alert"
          className="flex min-h-[320px] flex-col items-center justify-center gap-4 px-6 py-12 text-center"
        >
          <div className="space-y-1.5">
            <h2 className="text-lg font-semibold text-foreground">Something went wrong</h2>
            <p className="max-w-md text-sm text-muted-foreground">
              An unexpected display error occurred. You can retry without losing your session or
              reload the page.
            </p>
          </div>
          <div className="flex items-center gap-3">
            <Button type="button" variant="primary" onClick={this.handleReset}>
              Try again
            </Button>
            <Button
              type="button"
              variant="outline"
              onClick={() => window.location.reload()}
            >
              Reload page
            </Button>
          </div>
        </div>
      )
    }

    return this.props.children
  }
}

/**
 * Route-level fallback used by React Router `errorElement` so recoverable route errors
 * remain isolated inside the authenticated shell.
 */
export function RouteErrorFallback() {
  const error = useRouteError()
  const navigate = useNavigate()

  if (error) {
    console.error('Route error caught by RouteErrorFallback:', error)
  }

  return (
    <div
      role="alert"
      className="flex min-h-[320px] flex-col items-center justify-center gap-4 px-6 py-12 text-center"
    >
      <div className="space-y-1.5">
        <h2 className="text-lg font-semibold text-foreground">Unable to load this view</h2>
        <p className="max-w-md text-sm text-muted-foreground">
          A recoverable error occurred while rendering this page. Your session is still active.
        </p>
      </div>
      <div className="flex items-center gap-3">
        <Button type="button" variant="primary" onClick={() => navigate(0)}>
          Retry view
        </Button>
        <Button type="button" variant="outline" onClick={() => navigate('/workspaces')}>
          Go to workspaces
        </Button>
      </div>
    </div>
  )
}
