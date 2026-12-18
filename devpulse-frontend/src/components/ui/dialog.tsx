import { X } from 'lucide-react'
import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useId,
  useRef,
  useState,
  type HTMLAttributes,
  type ReactNode,
} from 'react'
import { useModalFocusAndEscape } from '@/lib/modal-accessibility'
import { cn } from '@/lib/utils'

interface DialogContextValue {
  titleId: string
  registerTitle: (id: string) => () => void
}

const DialogContext = createContext<DialogContextValue | null>(null)

export interface DialogProps {
  open: boolean
  onOpenChange: (open: boolean) => void
  children: ReactNode
  'aria-label'?: string
  'aria-labelledby'?: string
}

export function Dialog({
  open,
  onOpenChange,
  children,
  'aria-label': ariaLabel,
  'aria-labelledby': ariaLabelledBy,
}: DialogProps) {
  const dialogRef = useRef<HTMLDivElement>(null)
  const generatedId = useId()
  const defaultTitleId = `${generatedId}-title`
  const [registeredTitleId, setRegisteredTitleId] = useState<string | null>(null)

  const handleClose = useCallback(() => {
    onOpenChange(false)
  }, [onOpenChange])

  useModalFocusAndEscape({
    open,
    containerRef: dialogRef,
    onClose: handleClose,
  })

  const registerTitle = useCallback((id: string) => {
    setRegisteredTitleId(id)
    return () => {
      setRegisteredTitleId((current) => (current === id ? null : current))
    }
  }, [])

  if (!open) return null

  const resolvedAriaLabelledBy = ariaLabelledBy ?? registeredTitleId ?? undefined
  const resolvedAriaLabel = resolvedAriaLabelledBy ? undefined : (ariaLabel ?? 'Dialog')

  return (
    <DialogContext.Provider value={{ titleId: defaultTitleId, registerTitle }}>
      <div className="fixed inset-0 z-50 flex items-center justify-center p-4">
        <div
          className="fixed inset-0 bg-slate-900/40 backdrop-blur-[1px]"
          aria-hidden="true"
          onClick={handleClose}
        />
        <div
          ref={dialogRef}
          role="dialog"
          aria-modal="true"
          aria-labelledby={resolvedAriaLabelledBy}
          aria-label={resolvedAriaLabel}
          tabIndex={-1}
          className="relative z-10 w-full max-w-lg rounded-lg border border-slate-200 bg-white shadow-lg focus:outline-none"
        >
          {children}
        </div>
      </div>
    </DialogContext.Provider>
  )
}

export interface DialogHeaderProps extends HTMLAttributes<HTMLDivElement> {
  onClose?: () => void
}

export function DialogHeader({ className, onClose, children, ...props }: DialogHeaderProps) {
  return (
    <div
      className={cn('flex items-start justify-between border-b border-slate-100 px-5 py-4', className)}
      {...props}
    >
      <div className="space-y-1">{children}</div>
      {onClose && (
        <button
          type="button"
          onClick={onClose}
          aria-label="Close dialog"
          className="rounded-md p-1 text-slate-400 transition-colors hover:bg-slate-100 hover:text-slate-600 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-indigo-500 cursor-pointer"
        >
          <X className="h-4 w-4" />
        </button>
      )}
    </div>
  )
}

export function DialogTitle({ className, id, ...props }: HTMLAttributes<HTMLHeadingElement>) {
  const context = useContext(DialogContext)
  const resolvedId = id ?? context?.titleId
  const registerTitle = context?.registerTitle

  useEffect(() => {
    if (!registerTitle || !resolvedId) return
    return registerTitle(resolvedId)
  }, [registerTitle, resolvedId])

  return (
    <h2
      id={resolvedId}
      className={cn('text-base font-semibold text-slate-900', className)}
      {...props}
    />
  )
}

export function DialogDescription({ className, ...props }: HTMLAttributes<HTMLParagraphElement>) {
  return <p className={cn('text-xs text-slate-500', className)} {...props} />
}

export function DialogContent({ className, ...props }: HTMLAttributes<HTMLDivElement>) {
  return <div className={cn('px-5 py-4', className)} {...props} />
}

export function DialogFooter({ className, ...props }: HTMLAttributes<HTMLDivElement>) {
  return (
    <div
      className={cn(
        'flex items-center justify-end gap-2 border-t border-slate-100 bg-slate-50/60 px-5 py-3 rounded-b-lg',
        className,
      )}
      {...props}
    />
  )
}
