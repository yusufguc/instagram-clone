import { useAuth } from '../auth/useAuth'

export default function HomePage() {
  const { state } = useAuth()
  const username = state.status === 'authenticated' ? state.user.username : ''

  return (
    <div className="p-6">
      <h2 className="text-lg font-semibold">Hoş geldin, {username}</h2>
      <p className="mt-1 text-neutral-600">Akışın burada görünecek.</p>
    </div>
  )
}
