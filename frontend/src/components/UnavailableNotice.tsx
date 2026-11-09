import { WifiOff } from 'lucide-react'
import { useDocumentTitle } from '../lib/useDocumentTitle'
import { buttonClass } from './ui/button'
import { EmptyState } from './ui/states'

// Shown instead of the app when it started and the server did not answer: not the sign-in page (the user may well
// be signed in), and not an endless spinner.
export function UnavailableNotice({ onRetry }: { onRetry: () => void }) {
  useDocumentTitle('Sunucuya ulaşılamıyor')
  return (
    <EmptyState icon={WifiOff}>
      <p role="alert" className="font-semibold text-ink">Sunucuya ulaşılamıyor.</p>
      <p className="mt-1 text-sm">Bağlantını kontrol edip tekrar dene.</p>
      <button type="button" onClick={onRetry} className={`${buttonClass({ variant: 'primary', size: 'md' })} mt-5`}>
        Tekrar dene
      </button>
    </EmptyState>
  )
}
