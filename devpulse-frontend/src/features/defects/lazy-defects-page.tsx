import { lazy, Suspense } from 'react'
import { LoadingState } from '@/components/ui'

const DefectsPageImpl = lazy(() =>
  import('./defects-page').then((module) => ({
    default: module.DefectsPage,
  })),
)

export function LazyDefectsPage() {
  return (
    <Suspense fallback={<LoadingState label="Loading bug register..." />}>
      <DefectsPageImpl />
    </Suspense>
  )
}
