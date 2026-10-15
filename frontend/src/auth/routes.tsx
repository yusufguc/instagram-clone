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

// Hides the admin area from everyone but admins. This is only a courtesy for honest users: the API
// refuses non-admins on its own, so nothing here is relied on for security.
export function AdminRoute() {
  const { state } = useAuth()

  if (state.status === 'loading') {
    return <p className="p-6 text-neutral-500">Yükleniyor…</p>
  }
  if (state.status === 'anonymous') {
    return <Navigate to="/login" replace />
  }
  if (state.user.role !== 'ADMIN') {
    return <ForbiddenNotice />
  }
  return <Outlet />
}

export function ForbiddenNotice() {
  return (
    <div className="p-6 text-center">
      <p role="alert" className="text-neutral-700">Bu sayfaya erişim yetkin yok.</p>
    </div>
  )
}
