import { Navigate, Outlet, useLocation } from 'react-router'
import { pathToReturnTo } from './returnTo'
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
  const location = useLocation()

  if (state.status === 'loading') {
    return <p className="p-6 text-neutral-500">Yükleniyor…</p>
  }
  // Signing in flips the state to authenticated before the sign-in page can navigate, so this is the
  // redirect that actually runs: it has to go back to where the user was, not always to the feed.
  if (state.status === 'authenticated') {
    return <Navigate to={pathToReturnTo(location.state)} replace />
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
  if (state.status !== 'authenticated') {
    return null // unavailable: the app shows its own notice instead of any route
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
