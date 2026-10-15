import { useState } from 'react'
import { Link, Navigate, NavLink, Route, Routes } from 'react-router'
import { useAuth } from './auth/useAuth'
import { InboxProvider } from './inbox/InboxProvider'
import { useInbox } from './inbox/useInbox'
import { AdminRoute, ProtectedRoute, PublicOnlyRoute } from './auth/routes'
import DiscoverPage from './pages/DiscoverPage'
import AdminPage from './pages/AdminPage'
import FeedPage from './pages/FeedPage'
import NotificationsPage from './pages/NotificationsPage'
import NewPostPage from './pages/NewPostPage'
import LoginPage from './pages/LoginPage'
import FollowListPage from './pages/FollowListPage'
import SearchPage from './pages/SearchPage'
import ProfilePage from './pages/ProfilePage'
import PostDetailPage from './pages/PostDetailPage'
import RegisterPage from './pages/RegisterPage'

function Header() {
  const { state, logout } = useAuth()
  const [logoutError, setLogoutError] = useState<string | null>(null)
  const { total: inboxTotal } = useInbox()

  async function handleLogout() {
    setLogoutError(null)
    try {
      await logout()
    } catch {
      setLogoutError("Çıkış yapılamadı. Bağlantını kontrol edip tekrar dene.")
    }
  }

  const tabClass = ({ isActive }: { isActive: boolean }) =>
    isActive ? 'font-semibold text-neutral-900' : 'text-neutral-500 hover:text-neutral-900'

  return (
    <header className="border-b border-neutral-200 bg-white">
      <div className="mx-auto flex max-w-xl items-center justify-between px-4 py-3">
        <h1 className="text-xl font-semibold">InstaKlon</h1>
        {state.status === 'authenticated' && (
          <div className="flex items-center gap-4 text-sm">
            <nav aria-label="Ana gezinme" className="flex gap-4">
              <NavLink to="/" end className={tabClass}>Akış</NavLink>
              <NavLink to="/kesfet" className={tabClass}>Keşfet</NavLink>
              <NavLink to="/ara" className={tabClass}>Ara</NavLink>
              <NavLink to="/yeni" className={tabClass}>Yeni</NavLink>
                {state.user.role === 'ADMIN' && <NavLink to="/yonetim" className={tabClass}>Yönetim</NavLink>}
              <NavLink to="/bildirimler" className={tabClass}>
                Bildirimler
                {inboxTotal > 0 && (
                  <span className="ml-1 rounded-full bg-red-600 px-1.5 py-0.5 text-xs font-medium text-white">
                    {inboxTotal > 99 ? '99+' : inboxTotal}{' '}
                    <span className="sr-only">yeni</span>
                  </span>
                )}
              </NavLink>
            </nav>
            <span className="text-neutral-400" aria-hidden="true">|</span>
            <Link to={`/profil/${state.user.id}`} className="text-neutral-600 hover:underline">{state.user.username}</Link>
            <button type="button" onClick={() => void handleLogout()} className="text-neutral-600 underline">
              Çıkış yap
            </button>
          </div>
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
    <InboxProvider>
      <div className="min-h-screen bg-neutral-50 text-neutral-900">
        <Header />
        <main className="mx-auto max-w-xl px-4 py-2">
          <Routes>
            <Route element={<PublicOnlyRoute />}>
              <Route path="/login" element={<LoginPage />} />
              <Route path="/register" element={<RegisterPage />} />
            </Route>
            <Route element={<ProtectedRoute />}>
              <Route path="/" element={<FeedPage />} />
              <Route path="/kesfet" element={<DiscoverPage />} />
              <Route path="/yeni" element={<NewPostPage />} />
              <Route path="/gonderi/:id" element={<PostDetailPage />} />
              <Route path="/profil/:id" element={<ProfilePage />} />
              <Route path="/profil/:id/takipciler" element={<FollowListPage kind="followers" />} />
              <Route path="/profil/:id/takip-edilenler" element={<FollowListPage kind="following" />} />
              <Route path="/ara" element={<SearchPage />} />
              <Route path="/bildirimler" element={<NotificationsPage />} />
              <Route element={<AdminRoute />}>
                <Route path="/yonetim" element={<AdminPage />} />
              </Route>
            </Route>
            <Route path="*" element={<Navigate to="/" replace />} />
          </Routes>
        </main>
      </div>
    </InboxProvider>
  )
}
