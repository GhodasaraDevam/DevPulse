import type { ReactNode } from 'react'
import { AlertCircle, Info, RefreshCw } from 'lucide-react'
import { Badge, Button, Card, CardContent, CardDescription, CardHeader, CardTitle, LoadingState } from '@/components/ui'
import { getAnalyticsErrorPresentation } from '../lib/analytics-presentation.ts'

export interface MetricCardProps {
  title: string
  description?: string
  badge?: ReactNode
  controls?: ReactNode
  isLoading: boolean
  isError: boolean
  error: unknown
  errorContext?: 'project' | 'burndown' | 'metric'
  onRetry?: () => void
  isEmpty?: boolean
  emptyTitle?: string
  emptyDescription?: string
  limitations?: string[]
  children: ReactNode
}

export function MetricCard({
  title,
  description,
  badge,
  controls,
  isLoading,
  isError,
  error,
  errorContext = 'metric',
  onRetry,
  isEmpty = false,
  emptyTitle = 'No data available',
  emptyDescription = 'No matching analytics events have been recorded yet.',
  limitations = [],
  children,
}: MetricCardProps) {
  const errorInfo = isError ? getAnalyticsErrorPresentation(error, errorContext) : null

  return (
    <Card className="flex min-w-0 flex-col">
      <CardHeader className="gap-3 border-b border-slate-100 pb-4">
        <div className="flex flex-wrap items-start justify-between gap-2">
          <div className="min-w-0 space-y-1">
            <div className="flex flex-wrap items-center gap-2">
              <CardTitle as="h2">{title}</CardTitle>
              {badge}
            </div>
            {description && <CardDescription>{description}</CardDescription>}
          </div>
        </div>
        {controls && <div className="flex flex-wrap items-end gap-2.5 pt-1">{controls}</div>}
      </CardHeader>

      <CardContent className="flex flex-1 flex-col justify-between gap-4 pt-5">
        {isLoading ? (
          <LoadingState label={`Loading ${title.toLowerCase()}...`} className="py-10" />
        ) : errorInfo ? (
          <div
            role="alert"
            className="flex flex-col items-start gap-2.5 rounded-lg border border-rose-200/80 bg-rose-50/60 p-4 text-left"
          >
            <div className="flex items-center gap-2">
              <AlertCircle className="h-4 w-4 shrink-0 text-rose-600" aria-hidden="true" />
              <span className="text-xs font-semibold text-rose-900">{errorInfo.title}</span>
              {errorInfo.status !== null && (
                <Badge variant="danger">HTTP {errorInfo.status}</Badge>
              )}
            </div>
            <p className="text-xs leading-relaxed text-rose-800">{errorInfo.description}</p>
            {errorInfo.canRetry && onRetry && (
              <Button type="button" size="sm" variant="outline" onClick={onRetry}>
                <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
                Retry
              </Button>
            )}
          </div>
        ) : isEmpty ? (
          <div className="flex flex-col items-center justify-center rounded-lg border border-dashed border-slate-200 bg-slate-50/50 px-4 py-10 text-center">
            <p className="text-xs font-semibold text-slate-800">{emptyTitle}</p>
            <p className="mt-1 max-w-sm text-xs leading-relaxed text-slate-500">
              {emptyDescription}
            </p>
          </div>
        ) : (
          <div className="min-w-0 space-y-4">{children}</div>
        )}

        {!isLoading && !errorInfo && limitations.length > 0 && (
          <div className="rounded-md border border-slate-200/80 bg-slate-50/80 px-3 py-2.5">
            <div className="flex items-start gap-2">
              <Info className="mt-0.5 h-3.5 w-3.5 shrink-0 text-slate-500" aria-hidden="true" />
              <ul className="space-y-1 text-[11px] leading-relaxed text-slate-600">
                {limitations.map((item) => (
                  <li key={item}>{item}</li>
                ))}
              </ul>
            </div>
          </div>
        )}
      </CardContent>
    </Card>
  )
}
