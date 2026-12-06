import { Navigate, Outlet, useLocation } from 'react-router'
import { ShieldAlert } from 'lucide-react'
import { EmptyState, LoadingState } from '../components/ui/states'
import { useDocumentTitle } from '../lib/useDocumentTitle'
import { pathToReturnTo } from './returnTo'
import { useAuth } from './useAuth'

export function ProtectedRoute() {
  const { state } = useAuth()
  const location = useLocation()

  if (state.status === 'loading') {
    return <LoadingState />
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
    return <LoadingState />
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
    return <LoadingState />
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

// Both the route guard and a 403 from the server show this, so the tab says so instead of keeping the previous page's name.
export function ForbiddenNotice() {
  useDocumentTitle('Erişim yok')
  return (
    <EmptyState icon={ShieldAlert}>
      <p role="alert">Bu sayfaya erişim yetkin yok.</p>
    </EmptyState>
  )
}
