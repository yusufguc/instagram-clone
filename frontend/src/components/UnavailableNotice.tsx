import { useDocumentTitle } from '../lib/useDocumentTitle'

// Shown instead of the app when it started and the server did not answer: not the sign-in page (the user may well
// be signed in), and not an endless spinner.
export function UnavailableNotice({ onRetry }: { onRetry: () => void }) {
  useDocumentTitle('Sunucuya ulaşılamıyor')
  return (
    <div className="p-6 text-center">
      <p role="alert" className="text-ink">Sunucuya ulaşılamıyor.</p>
      <p className="mt-1 text-sm text-muted">Bağlantını kontrol edip tekrar dene.</p>
      <button type="button" onClick={onRetry}
        className="mt-3 rounded-lg bg-accent hover:opacity-90 px-3 py-2 text-sm font-semibold text-accent-ink">
        Tekrar dene
      </button>
    </div>
  )
}
