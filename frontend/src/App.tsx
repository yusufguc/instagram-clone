import { useEffect, useRef, useState } from 'react'
import { Link, NavLink, Route, Routes, useLocation } from 'react-router'
import { useAuth } from './auth/useAuth'
import { ErrorBoundary } from './components/ErrorBoundary'
import { UnavailableNotice } from './components/UnavailableNotice'
import { InboxProvider } from './inbox/InboxProvider'
import { useInbox } from './inbox/useInbox'
import { AdminRoute, ProtectedRoute, PublicOnlyRoute } from './auth/routes'
import DiscoverPage from './pages/DiscoverPage'
import AdminPage from './pages/AdminPage'
import RejectedPage from './pages/RejectedPage'
import FeedPage from './pages/FeedPage'
import NotificationsPage from './pages/NotificationsPage'
import NewPostPage from './pages/NewPostPage'
import LoginPage from './pages/LoginPage'
import FollowListPage from './pages/FollowListPage'
import SearchPage from './pages/SearchPage'
import ProfilePage from './pages/ProfilePage'
import PostDetailPage from './pages/PostDetailPage'
import NotFoundPage from './pages/NotFoundPage'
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
      <div className="mx-auto flex max-w-xl flex-wrap items-center justify-between gap-x-4 gap-y-2 px-4 py-3">
        <h1 className="text-xl font-semibold">InstaKlon</h1>
        {state.status === 'authenticated' && (
          <>
            {/* Second row on every width (visually); first in the tab order after the title. */}
            <nav aria-label="Ana gezinme"
              className="order-last -mx-1 flex w-full gap-4 overflow-x-auto px-1 pb-1 text-sm whitespace-nowrap">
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
            <div className="flex items-center gap-3 text-sm">
              <Link to={`/profil/${state.user.id}`} className="text-neutral-600 hover:underline">{state.user.username}</Link>
              <button type="button" onClick={() => void handleLogout()} className="text-neutral-600 underline">
                Çıkış yap
              </button>
            </div>
          </>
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

// A single-page app has no page load to reset things, so on every route change: back to the top, and
// focus on the content so a keyboard or screen-reader user starts reading the new page, not the old header.
function useRouteChangeEffects(mainRef: React.RefObject<HTMLElement | null>) {
  const { pathname } = useLocation()
  const previous = useRef(pathname)
  useEffect(() => {
    if (previous.current === pathname) return
    previous.current = pathname
    window.scrollTo(0, 0)
    mainRef.current?.focus({ preventScroll: true })
  }, [pathname, mainRef])
}

export default function App() {
  const mainRef = useRef<HTMLElement>(null)
  const { state, retry } = useAuth()
  const { pathname } = useLocation()
  useRouteChangeEffects(mainRef)

  return (
    <InboxProvider>
      <div className="min-h-screen bg-neutral-50 text-neutral-900">
        <a href="#main-content"
          className="sr-only rounded-md bg-white px-3 py-2 text-sm font-medium focus:not-sr-only focus:absolute focus:left-2 focus:top-2 focus:z-10">
          İçeriğe geç
        </a>
        <Header />
        <main id="main-content" ref={mainRef} tabIndex={-1} className="mx-auto max-w-xl px-4 py-2 focus:outline-none">
          <ErrorBoundary resetKey={pathname}>
            {state.status === 'unavailable' ? <UnavailableNotice onRetry={retry} /> : (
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
                    <Route path="/yonetim/reddedilenler" element={<RejectedPage />} />
                  </Route>
                </Route>
                <Route path="*" element={<NotFoundPage />} />
              </Routes>
            )}
          </ErrorBoundary>
        </main>
      </div>
    </InboxProvider>
  )
}
