import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import App from './App'
import { AuthProvider } from './auth/AuthProvider'
import { setAccessToken } from './auth/session'
import { adminUser, authBody, followRequestFixture, json, mockApi, postFixture, profileFixture, user } from './test/mockApi'

beforeEach(() => vi.mocked(window.scrollTo).mockClear())
afterEach(() => {
  setAccessToken(null)
  vi.unstubAllGlobals()
  document.title = ''
})

function renderApp(path = '/') {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <AuthProvider>
        <App />
      </AuthProvider>
    </MemoryRouter>,
  )
}

const signedIn = (me = user) => ({
  'POST /api/auth/refresh': () => json(200, authBody('tok')),
  'GET /api/users/me': () => json(200, me),
  'GET /api/notifications/unread-count': () => json(200, { count: 0 }),
  'GET /api/follow-requests/count': () => json(200, { count: 0 }),
  'GET /api/feed': () => json(200, []),
  'GET /api/discover': () => json(200, []),
  'GET /api/notifications': () => json(200, []),
  'GET /api/follow-requests': () => json(200, [followRequestFixture()].slice(1)),
  'GET /api/admin/moderation/flagged': () => json(200, []),
  'GET /api/posts/1': () => json(200, postFixture()),
  'GET /api/posts/1/comments': () => json(200, []),
  'GET /api/users/2': () => json(200, profileFixture()),
  'GET /api/users/2/posts': () => json(200, []),
  'GET /api/users/2/followers': () => json(200, []),
  'GET /api/users/2/following': () => json(200, []),
})
const signedOut = { 'POST /api/auth/refresh': () => json(401, { error: 'invalid credentials' }) }

describe('tab titles', () => {
  it.each([
    ['/', 'Akış'],
    ['/kesfet', 'Keşfet'],
    ['/yeni', 'Yeni gönderi'],
    ['/ara', 'Ara'],
    ['/bildirimler', 'Bildirimler'],
    ['/gonderi/1', 'bob gönderisi'],
    ['/profil/2', 'bob'],
    ['/profil/2/takipciler', 'Takipçiler: bob'],
    ['/profil/2/takip-edilenler', 'Takip edilenler: bob'],
    ['/boyle-bir-sayfa-yok', 'Sayfa bulunamadı'],
  ])('%s is titled "%s"', async (path, title) => {
    mockApi(signedIn())
    renderApp(path)
    await waitFor(() => expect(document.title).toBe(`${title} · InstaKlon`))
  })

  it('titles the rejected list', async () => {
    mockApi({ ...signedIn(adminUser), 'GET /api/admin/moderation/rejected': () => json(200, []) })
    renderApp('/yonetim/reddedilenler')
    await waitFor(() => expect(document.title).toBe('Reddedilenler · InstaKlon'))
  })

  it('titles the admin queue', async () => {
    mockApi(signedIn(adminUser))
    renderApp('/yonetim')
    await waitFor(() => expect(document.title).toBe('İnceleme kuyruğu · InstaKlon'))
  })

  it('titles the access-denied page, for the route guard and for a refused queue request', async () => {
    mockApi(signedIn())
    renderApp('/yonetim')
    await waitFor(() => expect(document.title).toBe('Erişim yok · InstaKlon'))
  })

  it('titles the access-denied page when the server refuses the queue', async () => {
    mockApi({ ...signedIn(adminUser), 'GET /api/admin/moderation/flagged': () => json(403, { error: 'forbidden' }) })
    renderApp('/yonetim')
    await waitFor(() => expect(document.title).toBe('Erişim yok · InstaKlon'))
  })

  it('titles the sign-in and sign-up pages', async () => {
    mockApi(signedOut)
    renderApp('/login')
    await waitFor(() => expect(document.title).toBe('Giriş yap · InstaKlon'))
    renderApp('/register')
    await waitFor(() => expect(document.title).toBe('Hesap oluştur · InstaKlon'))
  })

  it('titles a follow list by its kind alone until the owner is known', async () => {
    let release: () => void = () => {}
    mockApi({
      ...signedIn(),
      'GET /api/users/2/followers': () => new Promise<Response>((resolve) => { release = () => resolve(json(200, [])) }),
    })
    renderApp('/profil/2/takipciler')
    await waitFor(() => expect(document.title).toBe('Takipçiler · InstaKlon'))
    release()
    await waitFor(() => expect(document.title).toBe('Takipçiler: bob · InstaKlon'))
  })

  it('names the post by its author only once it has loaded', async () => {
    mockApi({ ...signedIn(), 'GET /api/posts/1': () => json(200, postFixture({ authorUsername: 'zeynep' })) })
    renderApp('/gonderi/1')
    await waitFor(() => expect(document.title).toBe('zeynep gönderisi · InstaKlon'))
  })
})

describe('unknown addresses', () => {
  it('shows a not-found page to someone who is signed in, with a way home', async () => {
    mockApi(signedIn())
    renderApp('/yok-boyle-bir-sayfa')

    expect(await screen.findByRole('heading', { name: 'Sayfa bulunamadı' })).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Ana sayfaya dön' })).toHaveAttribute('href', '/')
  })

  it('shows it to a visitor too, without sending them to the login page', async () => {
    mockApi(signedOut)
    renderApp('/yok-boyle-bir-sayfa')

    expect(await screen.findByRole('heading', { name: 'Sayfa bulunamadı' })).toBeInTheDocument()
    expect(screen.queryByRole('heading', { name: 'Giriş yap' })).not.toBeInTheDocument()
  })
})

describe('moving between pages', () => {
  it('has a skip link that points at the content', async () => {
    mockApi(signedIn())
    renderApp('/')
    await screen.findByRole('link', { name: 'Ara' })

    const skip = screen.getByRole('link', { name: 'İçeriğe geç' })
    expect(skip).toHaveAttribute('href', '#main-content')
    expect(document.getElementById('main-content')).toBe(screen.getByRole('main'))
  })

  it('does not steal focus or scroll on the first load', async () => {
    mockApi(signedIn())
    renderApp('/')
    await screen.findByRole('link', { name: 'Ara' })

    expect(window.scrollTo).not.toHaveBeenCalled()
    expect(screen.getByRole('main')).not.toHaveFocus()
  })

  it('goes back to the top and focuses the content when the page changes', async () => {
    mockApi(signedIn())
    renderApp('/')
    await userEvent.click(await screen.findByRole('link', { name: 'Keşfet' }))

    await waitFor(() => expect(screen.getByRole('main')).toHaveFocus())
    expect(window.scrollTo).toHaveBeenCalledWith(0, 0)
    expect(window.scrollTo).toHaveBeenCalledTimes(1)
  })

  it('marks the current tab for assistive technology', async () => {
    mockApi(signedIn())
    renderApp('/kesfet')
    expect(await screen.findByRole('link', { name: 'Keşfet' })).toHaveAttribute('aria-current', 'page')
    expect(screen.getByRole('link', { name: 'Akış' })).not.toHaveAttribute('aria-current')
  })

  it('keeps the whole header reachable: tabs, your name and sign-out are all there', async () => {
    mockApi(signedIn(adminUser))
    renderApp('/')
    const nav = within(await screen.findByRole('navigation', { name: 'Ana gezinme' }))
    for (const name of ['Akış', 'Keşfet', 'Ara', 'Yeni', 'Yönetim', 'Bildirimler']) {
      expect(nav.getByRole('link', { name })).toBeInTheDocument()
    }
    expect(screen.getByRole('link', { name: 'alice' })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Çıkış yap' })).toBeInTheDocument()
  })
})
