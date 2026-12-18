import { cva, type VariantProps } from 'class-variance-authority'
import { User } from 'lucide-react'
import { useState } from 'react'
import { cn } from '@/lib/utils'

const avatarVariants = cva(
  'relative inline-flex shrink-0 items-center justify-center overflow-hidden rounded-full border border-slate-200/80 bg-slate-100 font-medium text-slate-600 select-none',
  {
    variants: {
      size: {
        xs: 'h-6 w-6 text-[10px]',
        sm: 'h-7 w-7 text-xs',
        md: 'h-8 w-8 text-xs',
        lg: 'h-10 w-10 text-sm',
      },
    },
    defaultVariants: {
      size: 'md',
    },
  },
)

export interface AvatarProps extends VariantProps<typeof avatarVariants> {
  src?: string | null
  alt?: string
  fallback?: string
  className?: string
}

export function Avatar({ src, alt = '', fallback, size, className }: AvatarProps) {
  const [hasError, setHasError] = useState(false)

  return (
    <span className={cn(avatarVariants({ size }), className)}>
      {src && !hasError ? (
        <img
          src={src}
          alt={alt}
          className="h-full w-full object-cover"
          onError={() => setHasError(true)}
        />
      ) : fallback ? (
        <span>{fallback}</span>
      ) : (
        <User className="h-4 w-4 text-slate-400" aria-hidden="true" />
      )}
    </span>
  )
}
