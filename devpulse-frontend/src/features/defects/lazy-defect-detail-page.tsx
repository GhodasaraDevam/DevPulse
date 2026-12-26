import { lazy, Suspense } from 'react'
import { LoadingState } from '@/components/ui'

const DefectDetailPageImpl = lazy(() =>
  import('./defect-detail-page').then((module) => ({
    default: module.DefectDetailPage,
  })),
)

export function LazyDefectDetailPage() {
  return (
    <Suspense fallback={<LoadingState label="Loading defect record..." />}>
      <DefectDetailPageImpl />
    </Suspense>
  )
}
