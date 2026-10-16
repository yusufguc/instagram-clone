import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { StrictMode } from 'react'
import { MemoryRouter } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import App from './App'
import { AuthProvider } from './auth/AuthProvider'
import { getAccessToken, setAccessToken } from './auth/session'
import { adminUser, authBody, json, mockApi, postFixture, user } from './test/mockApi'

afterEach(() => {
  setAccessToken(null)
  vi.unstubAllGlobals()
})

function renderApp(path = '/', { strict = false } = {}) {
  const tree = (
    <MemoryRouter initialEntries={[path]}>
      <AuthProvider>
        <App />
      </AuthProvider>
    </MemoryRouter>
  )
  return render(strict ? <StrictMode>{tree}</StrictMode> : tree)
}

const loggedOut = { 'POST /api/auth/refresh': () => json(401, { error: 'invalid credentials' }) }
const loggedIn = {
  'POST /api/auth/refresh': () => json(200, authBody('tok')),
  'GET /api/users/me': () => json(200, user),
  'GET /api/feed': () => json(200, []),
}

async function fillAndSubmitLogin(email = 'alice@example.com', password = 'password123') {
  const person = userEvent.setup()
  await person.type(await screen.findByLabelText('E-posta'), email)
  await person.type(screen.getByLabelText('Şifre'), password)
  await person.click(screen.getByRole('button', { name: 'Giriş yap' }))
}

describe('session', () => {
  it('sends a visitor without a session to the login page', async () => {
    mockApi(loggedOut)
    renderApp('/')

    expect(await screen.findByRole('heading', { name: 'Giriş yap' })).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'InstaKlon' })).toBeInTheDocument()
  })

  it('restores the session on load from the refresh cookie', async () => {
    mockApi(loggedIn)
    renderApp('/')

    expect(await screen.findByRole('heading', { name: 'Akış' })).toBeInTheDocument()
    expect(screen.getByText('alice')).toBeInTheDocument()
  })

  it('shows the unread count on the notifications tab', async () => {
    mockApi({
      ...loggedIn,
      'GET /api/notifications/unread-count': () => json(200, { count: 3 }),
      'GET /api/follow-requests/count': () => json(200, { count: 2 }),
    })
    renderApp('/')

    expect(await screen.findByRole('link', { name: /Bildirimler.*5 yeni/ })).toHaveAttribute('href', '/bildirimler')
  })

  it('shows no badge when there is nothing new', async () => {
    mockApi({
      ...loggedIn,
      'GET /api/notifications/unread-count': () => json(200, { count: 0 }),
      'GET /api/follow-requests/count': () => json(200, { count: 0 }),
    })
    renderApp('/')

    expect(await screen.findByRole('link', { name: 'Bildirimler' })).toBeInTheDocument()
  })

  it('caps a huge count at 99+', async () => {
    mockApi({
      ...loggedIn,
      'GET /api/notifications/unread-count': () => json(200, { count: 150 }),
      'GET /api/follow-requests/count': () => json(200, { count: 0 }),
    })
    renderApp('/')

    expect(await screen.findByRole('link', { name: /Bildirimler.*99\+ yeni/ })).toBeInTheDocument()
  })

  describe('admin area', () => {
    const asAdmin = { ...loggedIn, 'GET /api/users/me': () => json(200, adminUser) }

    it('shows the Yönetim tab only to admins', async () => {
      mockApi(asAdmin)
      const view = renderApp('/')
      expect(await screen.findByRole('link', { name: 'Yönetim' })).toHaveAttribute('href', '/yonetim')
      view.unmount()

      mockApi(loggedIn)
      renderApp('/')
      await screen.findByRole('link', { name: 'Ara' })
      expect(screen.queryByRole('link', { name: 'Yönetim' })).not.toBeInTheDocument()
    })

    it('turns an ordinary user away from /yonetim without asking the API', async () => {
      const api = mockApi(loggedIn)
      renderApp('/yonetim')

      expect(await screen.findByText('Bu sayfaya erişim yetkin yok.')).toBeInTheDocument()
      expect(api.calls.some((call) => call.key.includes('/api/admin'))).toBe(false)
    })

    it('lets an admin into /yonetim', async () => {
      mockApi({ ...asAdmin, 'GET /api/admin/moderation/flagged': () => json(200, []) })
      renderApp('/yonetim')
      expect(await screen.findByText('İncelenecek gönderi yok.')).toBeInTheDocument()
    })

    it('lets an admin into the rejected list and turns an ordinary user away from it', async () => {
      mockApi({ ...asAdmin, 'GET /api/admin/moderation/rejected': () => json(200, []) })
      const view = renderApp('/yonetim/reddedilenler')
      expect(await screen.findByText('Reddedilmiş gönderi yok.')).toBeInTheDocument()
      view.unmount()

      const api = mockApi(loggedIn)
      renderApp('/yonetim/reddedilenler')
      expect(await screen.findByText('Bu sayfaya erişim yetkin yok.')).toBeInTheDocument()
      expect(api.calls.some((call) => call.key.includes('/api/admin'))).toBe(false)
    })

    it('sends a visitor who is not signed in to the login page', async () => {
      mockApi(loggedOut)
      renderApp('/yonetim')
      expect(await screen.findByRole('heading', { name: 'Giriş yap' })).toBeInTheDocument()
    })
  })

  it('has a search tab in the header', async () => {
    mockApi(loggedIn)
    renderApp('/')

    expect(await screen.findByRole('link', { name: 'Ara' })).toHaveAttribute('href', '/ara')
  })

  it('links your name in the header to your own profile', async () => {
    mockApi(loggedIn)
    renderApp('/')

    expect(await screen.findByRole('link', { name: 'alice' })).toHaveAttribute('href', '/profil/1')
  })

  it('refreshes only once even when React mounts the provider twice (StrictMode)', async () => {
    const api = mockApi(loggedIn)
    renderApp('/', { strict: true })

    await screen.findByRole('heading', { name: 'Akış' })
    expect(api.count('POST /api/auth/refresh')).toBe(1)
  })

  it('keeps a logged-in user away from the login page', async () => {
    mockApi(loggedIn)
    renderApp('/login')

    expect(await screen.findByRole('heading', { name: 'Akış' })).toBeInTheDocument()
  })

  it('logs out: calls the API, drops the token and returns to login', async () => {
    const api = mockApi({ ...loggedIn, 'POST /api/auth/logout': () => json(204) })
    renderApp('/')
    await screen.findByRole('heading', { name: 'Akış' })

    await userEvent.setup().click(screen.getByRole('button', { name: 'Çıkış yap' }))

    expect(await screen.findByRole('heading', { name: 'Giriş yap' })).toBeInTheDocument()
    expect(api.count('POST /api/auth/logout')).toBe(1)
    expect(getAccessToken()).toBeNull()
  })

  it('stays logged in and says so when the logout request cannot be sent', async () => {
    mockApi({
      ...loggedIn,
      'POST /api/auth/logout': () => {
        throw new TypeError('Failed to fetch')
      },
    })
    renderApp('/')
    await screen.findByRole('heading', { name: 'Akış' })

    await userEvent.setup().click(screen.getByRole('button', { name: 'Çıkış yap' }))

    expect(await screen.findByRole('alert')).toHaveTextContent('Çıkış yapılamadı')
    expect(screen.getByRole('heading', { name: 'Akış' })).toBeInTheDocument()
    expect(getAccessToken()).toBe('tok')
  })

  it('stays logged in when the server refuses the logout', async () => {
    mockApi({ ...loggedIn, 'POST /api/auth/logout': () => json(403) })
    renderApp('/')
    await screen.findByRole('heading', { name: 'Akış' })

    await userEvent.setup().click(screen.getByRole('button', { name: 'Çıkış yap' }))

    expect(await screen.findByRole('alert')).toHaveTextContent('Çıkış yapılamadı')
    expect(screen.getByRole('heading', { name: 'Akış' })).toBeInTheDocument()
  })
})

describe('login page', () => {
  it('logs in and lands on the home page', async () => {
    const api = mockApi({
      ...loggedOut,
      'POST /api/auth/login': () => json(200, authBody('tok')),
      'GET /api/users/me': () => json(200, user),
      'GET /api/feed': () => json(200, []),
    })
    renderApp('/login')

    await fillAndSubmitLogin()

    expect(await screen.findByRole('heading', { name: 'Akış' })).toBeInTheDocument()
    expect(await api.to('POST /api/auth/login')[0].request.json()).toEqual({
      email: 'alice@example.com',
      password: 'password123',
    })
    expect(getAccessToken()).toBe('tok')
  })

  it('shows a generic message for wrong credentials and stays on the page', async () => {
    mockApi({ ...loggedOut, 'POST /api/auth/login': () => json(401, { error: 'invalid credentials' }) })
    renderApp('/login')

    await fillAndSubmitLogin()

    expect(await screen.findByRole('alert')).toHaveTextContent('E-posta veya şifre hatalı.')
    expect(screen.getByRole('heading', { name: 'Giriş yap' })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Giriş yap' })).toBeEnabled()
  })

  it('says so when the server cannot be reached', async () => {
    mockApi({
      ...loggedOut,
      'POST /api/auth/login': () => {
        throw new TypeError('Failed to fetch')
      },
    })
    renderApp('/login')

    await fillAndSubmitLogin()

    expect(await screen.findByRole('alert')).toHaveTextContent('Sunucuya ulaşılamadı')
  })

  it('returns to the page the visitor was trying to open', async () => {
    mockApi({
      ...loggedOut,
      'POST /api/auth/login': () => json(200, authBody('tok')),
      'GET /api/users/me': () => json(200, user),
      'GET /api/feed': () => json(200, []),
    })
    renderApp('/')

    await fillAndSubmitLogin()

    expect(await screen.findByRole('heading', { name: 'Akış' })).toBeInTheDocument()
  })
})

describe('register page', () => {
  async function fillAndSubmitRegister() {
    const person = userEvent.setup()
    await person.type(await screen.findByLabelText('Kullanıcı adı'), 'alice')
    await person.type(screen.getByLabelText('E-posta'), 'alice@example.com')
    await person.type(screen.getByLabelText('Şifre'), 'password123')
    await person.click(screen.getByRole('button', { name: 'Kayıt ol' }))
  }

  it('creates the account and logs in', async () => {
    const api = mockApi({
      ...loggedOut,
      'POST /api/auth/register': () => json(201, authBody('tok')),
      'GET /api/users/me': () => json(200, user),
      'GET /api/feed': () => json(200, []),
    })
    renderApp('/register')

    await fillAndSubmitRegister()

    expect(await screen.findByRole('heading', { name: 'Akış' })).toBeInTheDocument()
    expect(await api.to('POST /api/auth/register')[0].request.json()).toEqual({
      username: 'alice',
      email: 'alice@example.com',
      password: 'password123',
    })
  })

  it('explains a duplicate email', async () => {
    mockApi({
      ...loggedOut,
      'POST /api/auth/register': () => json(409, { error: 'email already registered: alice@example.com' }),
    })
    renderApp('/register')

    await fillAndSubmitRegister()

    expect(await screen.findByRole('alert')).toHaveTextContent('Bu e-posta zaten kayıtlı.')
  })

  it('shows the server\'s field errors next to the fields', async () => {
    mockApi({
      ...loggedOut,
      'POST /api/auth/register': () => json(400, { username: "boyut '3' ile '50' arasında olmalı" }),
    })
    renderApp('/register')

    await fillAndSubmitRegister()

    const username = await screen.findByLabelText('Kullanıcı adı')
    await waitFor(() => expect(username).toHaveAttribute('aria-invalid', 'true'))
    expect(screen.getByText("boyut '3' ile '50' arasında olmalı")).toBeInTheDocument()
  })
})

describe('navigation', () => {
  it('switches between Akış and Keşfet from the header and marks the current one', async () => {
    const api = mockApi({ ...loggedIn, 'GET /api/discover': () => json(200, [postFixture({ caption: 'trending now' })]) })
    renderApp('/')
    await screen.findByRole('heading', { name: 'Akış' })
    expect(screen.getByRole('link', { name: 'Akış' })).toHaveAttribute('aria-current', 'page')
    expect(screen.getByRole('link', { name: 'Keşfet' })).not.toHaveAttribute('aria-current')

    await userEvent.setup().click(screen.getByRole('link', { name: 'Keşfet' }))

    expect(await screen.findByRole('heading', { name: 'Keşfet' })).toBeInTheDocument()
    expect(await screen.findByText(/trending now/)).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Keşfet' })).toHaveAttribute('aria-current', 'page')
    expect(api.count('GET /api/discover')).toBe(1)
  })

  it('shows no navigation to a visitor who is not signed in', async () => {
    mockApi(loggedOut)
    renderApp('/')

    await screen.findByRole('heading', { name: 'Giriş yap' })
    expect(screen.queryByRole('navigation')).not.toBeInTheDocument()
  })
})
