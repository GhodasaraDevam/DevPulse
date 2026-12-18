import { cva, type VariantProps } from 'class-variance-authority'
import type { HTMLAttributes } from 'react'
import { cn } from '@/lib/utils'

const badgeVariants = cva(
  'inline-flex items-center gap-1 rounded-md px-2 py-0.5 text-xs font-medium ring-1 ring-inset',
  {
    variants: {
      variant: {
        default: 'bg-slate-100 text-slate-700 ring-slate-200/80',
        brand: 'bg-indigo-50 text-indigo-700 ring-indigo-200/80',
        success: 'bg-emerald-50 text-emerald-700 ring-emerald-200/80',
        warning: 'bg-amber-50 text-amber-700 ring-amber-200/80',
        danger: 'bg-rose-50 text-rose-700 ring-rose-200/80',
        outline: 'bg-white text-slate-600 ring-slate-200',
      },
    },
    defaultVariants: {
      variant: 'default',
    },
  },
)

export interface BadgeProps
  extends HTMLAttributes<HTMLSpanElement>,
    VariantProps<typeof badgeVariants> {}

export function Badge({ className, variant, ...props }: BadgeProps) {
  return <span className={cn(badgeVariants({ variant }), className)} {...props} />
}
