import { useState, type FormEvent } from 'react'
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
    <div className="mx-auto mt-10 max-w-sm rounded-lg border border-neutral-200 bg-white p-6">
      <h2 className="mb-4 text-lg font-semibold">Giriş yap</h2>
      {state.status === 'anonymous' && state.sessionExpired && (
        <p role="status" className="mb-4 rounded-md bg-neutral-100 px-3 py-2 text-sm">
          Oturumunun süresi doldu. Devam etmek için tekrar giriş yap.
        </p>
      )}
      <form onSubmit={handleSubmit} className="space-y-4">
        <FormField label="E-posta" name="email" type="email" autoComplete="email" required value={email}
          onChange={(e) => setEmail(e.target.value)} />
        <FormField label="Şifre" name="password" type="password" autoComplete="current-password" required
          value={password} onChange={(e) => setPassword(e.target.value)} />
        {error && <p role="alert" className="text-sm text-red-600">{error}</p>}
        <button type="submit" disabled={submitting}
          className="w-full rounded-md bg-neutral-900 px-3 py-2 text-sm font-medium text-white disabled:opacity-50">
          {submitting ? 'Giriş yapılıyor…' : 'Giriş yap'}
        </button>
      </form>
      <p className="mt-4 text-sm text-neutral-600">
        Hesabın yok mu? <Link to="/register" className="font-medium text-neutral-900 underline">Kayıt ol</Link>
      </p>
    </div>
  )
}
