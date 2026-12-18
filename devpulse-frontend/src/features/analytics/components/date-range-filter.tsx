import { Button } from '@/components/ui'

export interface DateRangeFilterProps {
  idPrefix: string
  startDate: string
  endDate: string
  onStartDateChange: (value: string) => void
  onEndDateChange: (value: string) => void
  onClear: () => void
  validationError?: string | null
}

export function DateRangeFilter({
  idPrefix,
  startDate,
  endDate,
  onStartDateChange,
  onEndDateChange,
  onClear,
  validationError,
}: DateRangeFilterProps) {
  const startId = `${idPrefix}-start-date`
  const endId = `${idPrefix}-end-date`

  return (
    <div className="flex w-full flex-col gap-1.5">
      <div className="flex flex-wrap items-end gap-2">
        <div className="flex flex-col gap-1">
          <label htmlFor={startId} className="text-[11px] font-medium text-slate-600">
            Start date
          </label>
          <input
            id={startId}
            type="date"
            value={startDate}
            onChange={(e) => onStartDateChange(e.target.value)}
            className="h-8 rounded-md border border-slate-200 bg-white px-2 text-xs text-slate-900 shadow-2xs focus:border-indigo-500 focus:outline-none focus:ring-2 focus:ring-indigo-500/20"
          />
        </div>
        <div className="flex flex-col gap-1">
          <label htmlFor={endId} className="text-[11px] font-medium text-slate-600">
            End date
          </label>
          <input
            id={endId}
            type="date"
            value={endDate}
            onChange={(e) => onEndDateChange(e.target.value)}
            className="h-8 rounded-md border border-slate-200 bg-white px-2 text-xs text-slate-900 shadow-2xs focus:border-indigo-500 focus:outline-none focus:ring-2 focus:ring-indigo-500/20"
          />
        </div>
        {(startDate || endDate) && (
          <Button type="button" size="sm" variant="ghost" onClick={onClear} className="h-8">
            Clear
          </Button>
        )}
      </div>
      {validationError && (
        <p role="alert" className="text-xs font-medium text-rose-600">
          {validationError}
        </p>
      )}
    </div>
  )
}
