import { useDocumentTitle } from '../lib/useDocumentTitle'

// Shown instead of the app when it started and the server did not answer: not the sign-in page (the user may well
// be signed in), and not an endless spinner.
export function UnavailableNotice({ onRetry }: { onRetry: () => void }) {
  useDocumentTitle('Sunucuya ulaşılamıyor')
  return (
    <div className="p-6 text-center">
      <p role="alert" className="text-neutral-800">Sunucuya ulaşılamıyor.</p>
      <p className="mt-1 text-sm text-neutral-600">Bağlantını kontrol edip tekrar dene.</p>
      <button type="button" onClick={onRetry}
        className="mt-3 rounded-md bg-neutral-900 px-3 py-2 text-sm font-medium text-white">
        Tekrar dene
      </button>
    </div>
  )
}
