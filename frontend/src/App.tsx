import { useState } from 'react'
import { Navigate, Route, Routes } from 'react-router'
import { useAuth } from './auth/useAuth'
import { ProtectedRoute, PublicOnlyRoute } from './auth/routes'
import HomePage from './pages/HomePage'
import LoginPage from './pages/LoginPage'
import RegisterPage from './pages/RegisterPage'

function Header() {
  const { state, logout } = useAuth()
  const [logoutError, setLogoutError] = useState<string | null>(null)

  async function handleLogout() {
    setLogoutError(null)
    try {
      await logout()
    } catch {
      setLogoutError("Çıkış yapılamadı. Bağlantını kontrol edip tekrar dene.")
    }
  }

  return (
    <header className="border-b border-neutral-200 bg-white">
      <div className="mx-auto flex max-w-xl items-center justify-between px-4 py-3">
        <h1 className="text-xl font-semibold">InstaKlon</h1>
        {state.status === 'authenticated' && (
          <button type="button" onClick={() => void handleLogout()} className="text-sm text-neutral-600 underline">
            Çıkış yap
          </button>
        )}
      </div>
      {logoutError && (
        <p role="alert" className="mx-auto max-w-xl px-4 pb-2 text-sm text-red-600">
          {logoutError}
        </p>
      )}
    </header>
  )
}

export default function App() {
  return (
    <div className="min-h-screen bg-neutral-50 text-neutral-900">
      <Header />
      <main className="mx-auto max-w-xl px-4 py-2">
        <Routes>
          <Route element={<PublicOnlyRoute />}>
            <Route path="/login" element={<LoginPage />} />
            <Route path="/register" element={<RegisterPage />} />
          </Route>
          <Route element={<ProtectedRoute />}>
            <Route path="/" element={<HomePage />} />
          </Route>
          <Route path="*" element={<Navigate to="/" replace />} />
        </Routes>
      </main>
    </div>
  )
}
