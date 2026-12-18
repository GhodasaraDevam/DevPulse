import { Navigate, Outlet } from 'react-router-dom'
import { LoadingState } from '@/components/ui'
import { useAuth } from '@/features/auth/hooks/use-auth'

export function GuestRoute() {
  const { isInitializing, isAuthenticated } = useAuth()

  if (isInitializing) {
    return (
      <div className="flex min-h-screen items-center justify-center bg-slate-50">
        <LoadingState label="Restoring session..." />
      </div>
    )
  }

  if (isAuthenticated) {
    return <Navigate to="/workspaces" replace />
  }

  return <Outlet />
}
