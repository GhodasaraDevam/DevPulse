import { lazy, Suspense } from 'react'
import { LoadingState } from '@/components/ui'

const QaDashboardPageImpl = lazy(() =>
  import('./qa-dashboard-page').then((module) => ({
    default: module.QaDashboardPage,
  })),
)

export function LazyQaDashboardPage() {
  return (
    <Suspense fallback={<LoadingState label="Loading QA dashboard..." />}>
      <QaDashboardPageImpl />
    </Suspense>
  )
}
