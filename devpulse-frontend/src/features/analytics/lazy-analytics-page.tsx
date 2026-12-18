import { lazy, Suspense } from 'react'
import { LoadingState } from '@/components/ui'

const AnalyticsPageImpl = lazy(() =>
  import('./analytics-page.tsx').then((module) => ({
    default: module.AnalyticsPage,
  })),
)

export function LazyAnalyticsPage() {
  return (
    <Suspense fallback={<LoadingState label="Loading analytics..." />}>
      <AnalyticsPageImpl />
    </Suspense>
  )
}
