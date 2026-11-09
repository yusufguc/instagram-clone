import { Aperture, Compass, Heart, Home, LogOut, Search, Shield, SquarePlus } from 'lucide-react'
import { useEffect, useRef, useState } from 'react'
import { NavLink, Route, Routes, useLocation } from 'react-router'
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

const itemClass = ({ isActive }: { isActive: boolean }) =>
  `relative flex items-center gap-4 rounded-xl px-3 py-2.5 focus-visible:outline-2 focus-visible:outline-accent md:self-center lg:w-full lg:self-stretch ${
    isActive ? 'font-semibold text-ink' : 'text-muted hover:bg-subtle hover:text-ink'
  }`

const labelClass = 'sr-only text-sm lg:not-sr-only lg:text-base'

function Logo({ showWordmark, large = false }: { showWordmark: boolean; large?: boolean }) {
  return (
    <h1 className={`flex items-center ${large ? 'gap-3' : 'gap-2.5 md:px-3'}`}>
      <span aria-hidden="true"
        className={`flex items-center justify-center bg-accent text-accent-ink ${large ? 'size-10 rounded-xl' : 'size-8 rounded-lg'}`}>
        <Aperture size={large ? 24 : 20} />
      </span>
      <span className={`font-bold tracking-tight ${large ? 'text-2xl' : 'text-lg'} ${showWordmark ? 'md:sr-only lg:not-sr-only' : ''}`}>InstaKlon</span>
    </h1>
  )
}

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

  if (state.status !== 'authenticated') {
    return (
      <header className="flex flex-col items-center px-4 pt-12 pb-2 md:pt-16">
        <Logo showWordmark={false} large />
        <p className="mt-2 text-sm text-muted">Anlarını paylaş, takip ettiklerini kaçırma.</p>
      </header>
    )
  }

  const user = state.user
  const iconProps = (isActive: boolean) => ({ size: 24, 'aria-hidden': true, strokeWidth: isActive ? 2.5 : 2 }) as const
  const items = [
    { to: '/', label: 'Akış', Icon: Home, end: true },
    { to: '/kesfet', label: 'Keşfet', Icon: Compass },
    { to: '/ara', label: 'Ara', Icon: Search },
    { to: '/yeni', label: 'Yeni', Icon: SquarePlus },
  ]

  return (
    <>
      <header className="sticky top-0 z-10 flex h-14 items-center justify-between border-b border-line px-4 md:fixed md:inset-y-0 md:left-0 md:h-auto md:w-20 md:flex-col md:items-stretch md:justify-start md:border-b-0 md:border-r md:px-3 md:py-6 lg:w-64">
        {/* Blur lives on a sibling layer: backdrop-filter on the header would trap the fixed bottom nav inside it. */}
        <div aria-hidden="true" className="absolute inset-0 -z-10 bg-surface/90 backdrop-blur md:bg-surface" />
        <Logo showWordmark />
        <nav aria-label="Ana gezinme"
          className="fixed inset-x-0 bottom-0 z-20 flex h-[calc(3.5rem+env(safe-area-inset-bottom))] items-center justify-around border-t border-line bg-surface/90 px-2 pb-[env(safe-area-inset-bottom)] backdrop-blur md:static md:mt-8 md:h-auto md:flex-col md:items-stretch md:justify-start md:gap-1 md:border-t-0 md:bg-transparent md:px-0 md:pb-0 md:backdrop-blur-none">
          {items.map(({ to, label, Icon, end }) => (
            <NavLink key={to} to={to} end={end} className={itemClass}>
              {({ isActive }) => (<><Icon {...iconProps(isActive)} /><span className={labelClass}>{label}</span></>)}
            </NavLink>
          ))}
          <NavLink to="/bildirimler" className={itemClass}>
            {({ isActive }) => (
              <>
                <Heart {...iconProps(isActive)} />
                <span className={labelClass}>Bildirimler</span>
                {inboxTotal > 0 && (
                  <span className="absolute right-0 top-0 rounded-full bg-red-600 px-1.5 text-xs font-medium text-white lg:static lg:ml-auto lg:px-2 lg:py-0.5">
                    {inboxTotal > 99 ? '99+' : inboxTotal}{' '}
                    <span className="sr-only">yeni</span>
                  </span>
                )}
              </>
            )}
          </NavLink>
          {user.role === 'ADMIN' && (
            <NavLink to="/yonetim" className={itemClass}>
              {({ isActive }) => (<><Shield {...iconProps(isActive)} /><span className={labelClass}>Yönetim</span></>)}
            </NavLink>
          )}
          <NavLink to={`/profil/${user.id}`} className={itemClass}>
            <span aria-hidden="true" className="flex size-6 items-center justify-center rounded-full bg-accent text-xs font-bold text-accent-ink">
              {user.username.charAt(0).toUpperCase()}
            </span>
            <span className={labelClass}>{user.username}</span>
          </NavLink>
        </nav>
        <button type="button" onClick={() => void handleLogout()}
          className="flex items-center gap-4 rounded-xl px-3 py-2.5 text-muted hover:bg-subtle hover:text-ink focus-visible:outline-2 focus-visible:outline-accent md:mt-auto md:self-center lg:w-full lg:self-stretch">
          <LogOut size={24} aria-hidden="true" />
          <span className={labelClass}>Çıkış yap</span>
        </button>
      </header>
      {logoutError && (
        <div className="md:pl-20 lg:pl-64">
          <p role="alert" className="mx-auto max-w-xl px-4 pt-2 text-sm text-danger">
            {logoutError}
          </p>
        </div>
      )}
    </>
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
      <div className="min-h-screen">
        <a href="#main-content"
          className="sr-only rounded-md bg-surface px-3 py-2 text-sm font-medium focus:not-sr-only focus:absolute focus:left-2 focus:top-2 focus:z-10">
          İçeriğe geç
        </a>
        <Header />
        {/* The nav rail only exists when signed in, so only then reserve room for it. */}
        <main id="main-content" ref={mainRef} tabIndex={-1}
          className={`focus:outline-none ${state.status === 'authenticated' ? 'md:pl-20 lg:pl-64' : ''}`}>
          <div className="mx-auto max-w-xl px-4 pt-4 pb-24 md:pb-10">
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
          </div>
        </main>
      </div>
    </InboxProvider>
  )
}
