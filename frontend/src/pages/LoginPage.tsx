import { useState, type FormEvent } from 'react'
import { CircleAlert, Info, LoaderCircle } from 'lucide-react'
import { Link } from 'react-router'
import { ApiError } from '../api/errors'
import { useAuth } from '../auth/useAuth'
import { FormField } from '../components/FormField'
import { useDocumentTitle } from '../lib/useDocumentTitle'

export default function LoginPage() {
  useDocumentTitle('Giriş yap')
  const { login, state } = useAuth()

  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const [error, setError] = useState<string | null>(null)
  const [submitting, setSubmitting] = useState(false)

  async function handleSubmit(event: FormEvent) {
    event.preventDefault()
    setError(null)
    setSubmitting(true)
    try {
      // Signing in turns the session on, and PublicOnlyRoute then sends the user back where they were.
      await login(email, password)
    } catch (e) {
      setError(
        e instanceof ApiError
          ? e.status === 401
            ? 'E-posta veya şifre hatalı.'
            : e.message
          : 'Sunucuya ulaşılamadı. Lütfen tekrar dene.',
      )
      setSubmitting(false)
    }
  }

  return (
    <>
      <div className="mx-auto mt-6 w-full max-w-sm rounded-2xl border border-line bg-surface p-6 sm:p-8 shadow-sm">
        <h2 className="text-xl font-bold">Giriş yap</h2>
        <p className="mt-1 mb-6 text-sm text-muted">Tekrar hoş geldin.</p>
        {state.status === 'anonymous' && state.sessionExpired && (
          <p role="status" className="mb-4 flex gap-2 rounded-lg border border-accent/30 bg-accent/10 px-3 py-2 text-sm">
            <Info size={18} aria-hidden="true" className="mt-px shrink-0" />
            Oturumunun süresi doldu. Devam etmek için tekrar giriş yap.
          </p>
        )}
        <form onSubmit={handleSubmit} className="space-y-4">
          <FormField label="E-posta" name="email" type="email" autoComplete="email" required value={email}
            onChange={(e) => setEmail(e.target.value)} />
          <FormField label="Şifre" name="password" type="password" autoComplete="current-password" required
            value={password} onChange={(e) => setPassword(e.target.value)} />
          {error && (
          <p role="alert" className="flex gap-2 rounded-lg border border-danger/30 bg-danger/10 px-3 py-2 text-sm text-danger">
            <CircleAlert size={18} aria-hidden="true" className="mt-px shrink-0" />
            {error}
          </p>
        )}
          <button type="submit" disabled={submitting}
          className="flex h-11 w-full items-center justify-center gap-2 rounded-lg bg-accent text-sm font-semibold text-accent-ink hover:opacity-90 disabled:opacity-50">
          {submitting && <LoaderCircle size={18} aria-hidden="true" className="motion-safe:animate-spin" />}
          {submitting ? 'Giriş yapılıyor…' : 'Giriş yap'}
        </button>
        </form>
      </div>
      <p className="mt-4 text-center text-sm text-muted">
        Hesabın yok mu? <Link to="/register" className="font-semibold text-accent hover:underline">Kayıt ol</Link>
      </p>
    </>
  )
}
