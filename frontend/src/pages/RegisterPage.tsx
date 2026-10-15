import { useState, type FormEvent } from 'react'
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
          setError('Bu e-posta zaten kayıtlı.')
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
    <div className="mx-auto mt-10 max-w-sm rounded-lg border border-neutral-200 bg-white p-6">
      <h2 className="mb-4 text-lg font-semibold">Hesap oluştur</h2>
      <form onSubmit={handleSubmit} className="space-y-4">
        <FormField label="Kullanıcı adı" name="username" autoComplete="username" required minLength={3} maxLength={50}
          value={username} onChange={(e) => setUsername(e.target.value)} error={fieldErrors.username} />
        <FormField label="E-posta" name="email" type="email" autoComplete="email" required value={email}
          onChange={(e) => setEmail(e.target.value)} error={fieldErrors.email} />
        <FormField label="Şifre" name="password" type="password" autoComplete="new-password" required
          minLength={8} value={password} onChange={(e) => setPassword(e.target.value)} error={fieldErrors.password} />
        {error && <p role="alert" className="text-sm text-red-600">{error}</p>}
        <button type="submit" disabled={submitting}
          className="w-full rounded-md bg-neutral-900 px-3 py-2 text-sm font-medium text-white disabled:opacity-50">
          {submitting ? 'Hesap oluşturuluyor…' : 'Kayıt ol'}
        </button>
      </form>
      <p className="mt-4 text-sm text-neutral-600">
        Zaten hesabın var mı? <Link to="/login" className="font-medium text-neutral-900 underline">Giriş yap</Link>
      </p>
    </div>
  )
}
