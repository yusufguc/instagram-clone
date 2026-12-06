import { useState, type FormEvent } from 'react'
import { CircleAlert, LoaderCircle } from 'lucide-react'
import { Link, useNavigate } from 'react-router'
import { ApiError } from '../api/errors'
import { useAuth } from '../auth/useAuth'
import { FormField } from '../components/FormField'
import { useDocumentTitle } from '../lib/useDocumentTitle'

export default function RegisterPage() {
  useDocumentTitle('Hesap oluştur')
  const { register } = useAuth()
  const navigate = useNavigate()

  const [username, setUsername] = useState('')
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const [error, setError] = useState<string | null>(null)
  const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({})
  const [submitting, setSubmitting] = useState(false)

  async function handleSubmit(event: FormEvent) {
    event.preventDefault()
    setError(null)
    setFieldErrors({})
    setSubmitting(true)
    try {
      await register(username, email, password)
      navigate('/', { replace: true })
    } catch (e) {
      if (e instanceof ApiError) {
        setFieldErrors(e.fieldErrors)
        if (e.status === 409) {
          // The API says which one is taken: "username already taken: ..." or "email already registered: ...".
          setError(e.serverError?.startsWith('username already taken') ? 'Bu kullanıcı adı alınmış.' : 'Bu e-posta zaten kayıtlı.')
        } else if (Object.keys(e.fieldErrors).length === 0) {
          setError(e.message)
        }
      } else {
        setError('Sunucuya ulaşılamadı. Lütfen tekrar dene.')
      }
      setSubmitting(false)
    }
  }

  return (
    <>
      <div className="mx-auto mt-6 w-full max-w-sm rounded-2xl border border-line bg-surface p-6 sm:p-8 shadow-sm">
        <h2 className="text-xl font-bold">Hesap oluştur</h2>
        <p className="mt-1 mb-6 text-sm text-muted">Birkaç saniyede hesabını oluştur.</p>
        <form onSubmit={handleSubmit} className="space-y-4">
          <FormField label="Kullanıcı adı" name="username" autoComplete="username" required minLength={3} maxLength={30}
            pattern="[A-Za-z0-9._]{3,30}" title="3–30 karakter: harf, rakam, . ve _"
            hint="3–30 karakter: harf, rakam, . ve _" value={username} onChange={(e) => setUsername(e.target.value)} error={fieldErrors.username} />
          <FormField label="E-posta" name="email" type="email" autoComplete="email" required value={email}
            onChange={(e) => setEmail(e.target.value)} error={fieldErrors.email} />
          <FormField label="Şifre" name="password" type="password" autoComplete="new-password" required
            minLength={8} hint="En az 8 karakter" value={password} onChange={(e) => setPassword(e.target.value)}
            error={fieldErrors.password} />
          {error && (
          <p role="alert" className="flex gap-2 rounded-lg border border-danger/30 bg-danger/10 px-3 py-2 text-sm text-danger">
            <CircleAlert size={18} aria-hidden="true" className="mt-px shrink-0" />
            {error}
          </p>
        )}
          <button type="submit" disabled={submitting}
          className="flex h-11 w-full items-center justify-center gap-2 rounded-lg bg-accent text-sm font-semibold text-accent-ink hover:opacity-90 disabled:opacity-50">
          {submitting && <LoaderCircle size={18} aria-hidden="true" className="motion-safe:animate-spin" />}
          {submitting ? 'Hesap oluşturuluyor…' : 'Kayıt ol'}
        </button>
        </form>
      </div>
      <p className="mt-4 text-center text-sm text-muted">
        Zaten hesabın var mı? <Link to="/login" className="font-semibold text-accent hover:underline">Giriş yap</Link>
      </p>
    </>
  )
}
