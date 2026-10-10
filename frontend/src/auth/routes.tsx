import { Navigate, Outlet, useLocation } from 'react-router'
import { useAuth } from './useAuth'

export function ProtectedRoute() {
  const { state } = useAuth()
  const location = useLocation()

  if (state.status === 'loading') {
    return <p className="p-6 text-neutral-500">Yükleniyor…</p>
  }
  if (state.status === 'anonymous') {
    return <Navigate to="/login" replace state={{ from: location }} />
  }
  return <Outlet />
}

export function PublicOnlyRoute() {
  const { state } = useAuth()

  if (state.status === 'loading') {
    return <p className="p-6 text-neutral-500">Yükleniyor…</p>
  }
  if (state.status === 'authenticated') {
    return <Navigate to="/" replace />
  }
  return <Outlet />
}
