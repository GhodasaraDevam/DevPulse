import { RouterProvider } from 'react-router-dom'
import { ErrorBoundary } from '@/components/shared/error-boundary'
import { AppProviders } from './providers'
import { router } from './router'

export function App() {
  return (
    <AppProviders>
      <ErrorBoundary>
        <RouterProvider router={router} />
      </ErrorBoundary>
    </AppProviders>
  )
}
