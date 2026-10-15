import { act, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, useLocation } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import App from './../App'
import { AuthProvider } from './AuthProvider'
import { notifySessionExpired, setAccessToken } from './session'
import { authBody, json, mockApi, postFixture, user } from '../test/mockApi'

afterEach(() => {
  setAccessToken(null)
  vi.unstubAllGlobals()
})

const EXPIRED = 'Oturumunun süresi doldu. Devam etmek için tekrar giriş yap.'

function Where() {
  const { pathname, search } = useLocation()
  return <p data-testid="where">{pathname + search}</p>
}

function renderApp(path = '/') {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <AuthProvider>
        <App />
        <Where />
      </AuthProvider>
    </MemoryRouter>,
  )
}

// Signed in at load; from then on the server refuses the access token and the refresh token.
function sessionThatExpires() {
  let refreshes = 0
  return {
    'POST /api/auth/refresh': () => (++refreshes === 1 ? json(200, authBody('tok')) : json(401, { error: 'invalid credentials' })),
    'GET /api/users/me': () => json(200, user),
    'GET /api/notifications/unread-count': () => json(200, { count: 0 }),
    'GET /api/follow-requests/count': () => json(200, { count: 0 }),
    'GET /api/feed': () => json(401, { error: 'expired' }),
    'GET /api/discover': () => json(200, []),
    'POST /api/auth/login': () => json(200, authBody('fresh')),
  }
}

describe('a session that runs out while the app is open', () => {
  it('sends the user to the sign-in page and says why', async () => {
    mockApi(sessionThatExpires())
    renderApp('/')

    expect(await screen.findByRole('heading', { name: 'Giriş yap' })).toBeInTheDocument()
    expect(screen.getByRole('status')).toHaveTextContent(EXPIRED)
  })
})

describe('signing in again after an expiry', () => {
  it('returns to the page that was open and drops the message', async () => {
    let refreshes = 0
    mockApi({
      'POST /api/auth/refresh': () => (++refreshes === 1 ? json(200, authBody('tok')) : json(401, { error: 'invalid credentials' })),
      'GET /api/users/me': () => json(200, user),
      'GET /api/notifications/unread-count': () => json(200, { count: 0 }),
      'GET /api/follow-requests/count': () => json(200, { count: 0 }),
      'GET /api/feed': () => json(401, { error: 'expired' }),
      'POST /api/auth/login': () => json(200, authBody('fresh')),
    })
    renderApp('/')
    await screen.findByText(EXPIRED)

    const person = userEvent.setup()
    await person.type(screen.getByLabelText('E-posta'), 'alice@example.com')
    await person.type(screen.getByLabelText('Şifre'), 'password123')
    await person.click(screen.getByRole('button', { name: 'Giriş yap' }))

    expect(await screen.findByRole('link', { name: 'Keşfet' })).toBeInTheDocument()
    expect(screen.queryByText(EXPIRED)).not.toBeInTheDocument()
  })
})

describe('returning after signing in', () => {
  // The page that was open when the session ran out is a page other than the feed, so a redirect to "/"
  // cannot pass for the right answer.
  it('goes back to exactly the page that was open, not to the feed', async () => {
    let refreshes = 0
    let signedInAgain = false
    mockApi({
      'POST /api/auth/refresh': () => (++refreshes === 1 ? json(200, authBody('tok')) : json(401, { error: 'invalid credentials' })),
      'GET /api/users/me': () => json(200, user),
      'GET /api/notifications/unread-count': () => json(200, { count: 0 }),
      'GET /api/follow-requests/count': () => json(200, { count: 0 }),
      'GET /api/discover': () => (signedInAgain ? json(200, [postFixture({ caption: 'trending one' })]) : json(401, { error: 'expired' })),
      'GET /api/feed': () => json(200, [postFixture({ caption: 'feed one' })]),
      'POST /api/auth/login': () => { signedInAgain = true; return json(200, authBody('fresh')) },
    })
    renderApp('/kesfet')
    await screen.findByText(EXPIRED)

    const person = userEvent.setup()
    await person.type(screen.getByLabelText('E-posta'), 'alice@example.com')
    await person.type(screen.getByLabelText('Şifre'), 'password123')
    await person.click(screen.getByRole('button', { name: 'Giriş yap' }))

    expect(await screen.findByText(/trending one/)).toBeInTheDocument()
    expect(screen.queryByText(/feed one/)).not.toBeInTheDocument()
    expect(screen.getByTestId('where')).toHaveTextContent('/kesfet')
  })

  it('keeps the query string of that page too', async () => {
    let refreshes = 0
    let signedInAgain = false
    const api = mockApi({
      'POST /api/auth/refresh': () => (++refreshes === 1 ? json(200, authBody('tok')) : json(401, { error: 'invalid credentials' })),
      'GET /api/users/me': () => json(200, user),
      // the badge asks on every page, so the session runs out whatever page is open
      'GET /api/notifications/unread-count': () => (signedInAgain ? json(200, { count: 0 }) : json(401, { error: 'expired' })),
      'GET /api/follow-requests/count': () => json(200, { count: 0 }),
      'POST /api/auth/login': () => { signedInAgain = true; return json(200, authBody('fresh')) },
    })
    renderApp('/ara?q=ayse')
    await screen.findByText(EXPIRED)
    const person = userEvent.setup()
    await person.type(screen.getByLabelText('E-posta'), 'alice@example.com')
    await person.type(screen.getByLabelText('Şifre'), 'password123')
    await person.click(screen.getByRole('button', { name: 'Giriş yap' }))

    expect(await screen.findByRole('heading', { name: 'Ara' })).toBeInTheDocument()
    expect(screen.getByTestId('where')).toHaveTextContent('/ara?q=ayse')
    expect(api.count('POST /api/auth/login')).toBe(1)
  })
})

describe('the sign-in page without an expiry', () => {
  it('shows no such message to a first-time visitor', async () => {
    mockApi({ 'POST /api/auth/refresh': () => json(401, { error: 'invalid credentials' }) })
    renderApp('/login')
    await screen.findByRole('heading', { name: 'Giriş yap' })
    expect(screen.queryByText(EXPIRED)).not.toBeInTheDocument()
  })

  it('shows no such message after the user signed out themselves', async () => {
    mockApi({
      'POST /api/auth/refresh': () => json(200, authBody('tok')),
      'GET /api/users/me': () => json(200, user),
      'GET /api/notifications/unread-count': () => json(200, { count: 0 }),
      'GET /api/follow-requests/count': () => json(200, { count: 0 }),
      'GET /api/feed': () => json(200, [postFixture()]),
      'POST /api/auth/logout': () => json(204),
    })
    renderApp('/')
    await userEvent.click(await screen.findByRole('button', { name: 'Çıkış yap' }))

    expect(await screen.findByRole('heading', { name: 'Giriş yap' })).toBeInTheDocument()
    expect(screen.queryByText(EXPIRED)).not.toBeInTheDocument()
  })

  it('ignores a late "expired" signal that arrives after the user already signed out', async () => {
    mockApi({
      'POST /api/auth/refresh': () => json(200, authBody('tok')),
      'GET /api/users/me': () => json(200, user),
      'GET /api/notifications/unread-count': () => json(200, { count: 0 }),
      'GET /api/follow-requests/count': () => json(200, { count: 0 }),
      'GET /api/feed': () => json(200, []),
      'POST /api/auth/logout': () => json(204),
    })
    renderApp('/')
    await userEvent.click(await screen.findByRole('button', { name: 'Çıkış yap' }))
    await screen.findByRole('heading', { name: 'Giriş yap' })

    act(() => notifySessionExpired()) // e.g. a request that was still in flight when the user signed out
    expect(screen.queryByText(EXPIRED)).not.toBeInTheDocument()
  })
})
