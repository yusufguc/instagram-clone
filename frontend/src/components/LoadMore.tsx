type LoadMoreProps = {
  onClick: () => void
  state: 'idle' | 'loading' | 'error'
  label?: string
}

// The control under a list that can be walked further. A failed attempt keeps the list and
// offers another go; it never replaces what is already on screen.
export function LoadMore({ onClick, state, label = 'Daha fazla göster' }: LoadMoreProps) {
  return (
    <div className="py-4 text-center">
      {state === 'error' && (
        <p role="alert" className="mb-2 text-sm text-danger">Daha fazlası yüklenemedi.</p>
      )}
      <button type="button" onClick={onClick} disabled={state === 'loading'}
        className="rounded-lg border border-line bg-surface px-4 py-2 text-sm font-medium hover:bg-subtle disabled:opacity-50">
        {state === 'loading' ? 'Yükleniyor…' : state === 'error' ? 'Tekrar dene' : label}
      </button>
    </div>
  )
}
