import { AlertCircle } from 'lucide-react'
import { useState, type FormEvent } from 'react'
import {
  Button,
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
  Input,
} from '@/components/ui'

export interface ConfirmDialogProps {
  open: boolean
  onOpenChange: (open: boolean) => void
  title: string
  description: string
  confirmLabel: string
  confirmVariant?: 'primary' | 'danger'
  isPending?: boolean
  errorMessage?: string | null
  requiredText?: string
  requiredTextLabel?: string
  onConfirm: () => Promise<void> | void
}

export function ConfirmDialog({
  open,
  onOpenChange,
  title,
  description,
  confirmLabel,
  confirmVariant = 'primary',
  isPending = false,
  errorMessage = null,
  requiredText,
  requiredTextLabel,
  onConfirm,
}: ConfirmDialogProps) {
  const [typedText, setTypedText] = useState('')

  const handleClose = () => {
    if (isPending) return
    setTypedText('')
    onOpenChange(false)
  }

  const isConfirmationSatisfied = requiredText ? typedText === requiredText : true

  const handleSubmit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    if (isPending || !isConfirmationSatisfied) return
    await onConfirm()
  }

  return (
    <Dialog open={open} onOpenChange={handleClose}>
      <DialogHeader onClose={handleClose}>
        <DialogTitle>{title}</DialogTitle>
        <DialogDescription>{description}</DialogDescription>
      </DialogHeader>

      <form onSubmit={handleSubmit} noValidate>
        {(errorMessage || requiredText) && (
          <DialogContent className="space-y-4">
            {errorMessage && (
              <div
                role="alert"
                className="flex items-start gap-2 rounded-md border border-rose-200 bg-rose-50 px-3 py-2 text-xs text-rose-700"
              >
                <AlertCircle className="mt-0.5 h-3.5 w-3.5 shrink-0" aria-hidden="true" />
                <span>{errorMessage}</span>
              </div>
            )}

            {requiredText && (
              <div className="space-y-1.5">
                <label
                  htmlFor="confirm-required-text"
                  className="block text-xs font-medium text-slate-700"
                >
                  {requiredTextLabel ?? `Type "${requiredText}" to confirm`}
                </label>
                <Input
                  id="confirm-required-text"
                  type="text"
                  value={typedText}
                  onChange={(e) => setTypedText(e.target.value)}
                  placeholder={requiredText}
                  disabled={isPending}
                  autoFocus
                />
              </div>
            )}
          </DialogContent>
        )}

        <DialogFooter>
          <Button type="button" variant="secondary" onClick={handleClose} disabled={isPending}>
            Cancel
          </Button>
          <Button
            type="submit"
            variant={confirmVariant}
            isLoading={isPending}
            disabled={isPending || !isConfirmationSatisfied}
          >
            {confirmLabel}
          </Button>
        </DialogFooter>
      </form>
    </Dialog>
  )
}
