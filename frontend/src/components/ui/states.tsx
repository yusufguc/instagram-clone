import { LoaderCircle, type LucideIcon } from 'lucide-react'
import type { ReactNode } from 'react'
import { buttonClass } from './button'

export function LoadingState({ text = 'Yükleniyor…' }: { text?: string }) {
  return (
    <div role="status" className="flex flex-col items-center gap-3 py-12 text-center text-sm text-muted">
      <LoaderCircle size={28} aria-hidden="true" className="motion-safe:animate-spin" />
      <span>{text}</span>
    </div>
  )
}

export function ErrorState({ message, onRetry }: { message: string; onRetry?: () => void }) {
  return (
    <div className="flex flex-col items-center gap-4 py-12 text-center">
      <p role="alert" className="text-danger">{message}</p>
      {onRetry && (
        <button type="button" onClick={onRetry} className={buttonClass({ variant: 'primary', size: 'sm' })}>
          Tekrar dene
        </button>
      )}
    </div>
  )
}

export function EmptyState({ icon: Icon, children }: { icon: LucideIcon; children: ReactNode }) {
  return (
    <div className="flex flex-col items-center gap-3 py-12 text-center">
      <span aria-hidden="true" className="flex size-12 items-center justify-center rounded-full bg-subtle text-muted">
        <Icon size={24} />
      </span>
      <div className="text-muted">{children}</div>
    </div>
  )
}
