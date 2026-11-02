import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, useLocation } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import App from '../App'
import { AuthProvider } from './AuthProvider'
import { setAccessToken } from './session'
import { authBody, json, mockApi, postFixture, user } from '../test/mockApi'

afterEach(() => {
  setAccessToken(null)
  vi.unstubAllGlobals()
  document.title = ''
})

function Where() {
  const { pathname } = useLocation()
  return <p data-testid="where">{pathname}</p>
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

const DOWN = 'Sunucuya ulaşılamıyor.'
const signedInRoutes = {
  'GET /api/users/me': () => json(200, user),
  'GET /api/notifications/unread-count': () => json(200, { count: 0 }),
  'GET /api/follow-requests/count': () => json(200, { count: 0 }),
  'GET /api/feed': () => json(200, [postFixture({ caption: 'feed one' })]),
  'GET /api/posts/1': () => json(200, postFixture({ caption: 'post one' })),
  'GET /api/posts/1/comments': () => json(200, []),
}
const networkError = () => {
  throw new TypeError('Failed to fetch')
}

describe('starting the app while the server cannot be reached', () => {
  it('says so, with a retry, instead of showing the sign-in page to someone who may be signed in', async () => {
    mockApi({ 'POST /api/auth/refresh': networkError })
    renderApp('/')

    expect(await screen.findByRole('alert')).toHaveTextContent(DOWN)
    expect(screen.getByRole('button', { name: 'Tekrar dene' })).toBeInTheDocument()
    expect(screen.queryByRole('heading', { name: 'Giriş yap' })).not.toBeInTheDocument()
    expect(screen.queryByRole('navigation', { name: 'Ana gezinme' })).not.toBeInTheDocument()
    // The title is set in an effect that can run after the alert is on screen.
    await waitFor(() => expect(document.title).toBe('Sunucuya ulaşılamıyor · InstaKlon'))
  })

  it.each([500, 502, 503, 504])('treats a %i from the refresh the same way', async (status) => {
    mockApi({ 'POST /api/auth/refresh': () => json(status, { error: 'try later' }) })
    renderApp('/')
    expect(await screen.findByRole('alert')).toHaveTextContent(DOWN)
    expect(screen.queryByRole('heading', { name: 'Giriş yap' })).not.toBeInTheDocument()
  })

  it('still shows the sign-in page to someone who is simply not signed in (401)', async () => {
    mockApi({ 'POST /api/auth/refresh': () => json(401, { error: 'invalid credentials' }) })
    renderApp('/')
    expect(await screen.findByRole('heading', { name: 'Giriş yap' })).toBeInTheDocument()
    expect(screen.queryByText(DOWN)).not.toBeInTheDocument()
  })

  it('carries on to the page that was asked for once a retry gets through', async () => {
    let up = false
    mockApi({
      'POST /api/auth/refresh': () => (up ? json(200, authBody('tok')) : json(503, { error: 'try later' })),
      ...signedInRoutes,
    })
    renderApp('/gonderi/1')
    await screen.findByText(DOWN)

    up = true
    await userEvent.click(screen.getByRole('button', { name: 'Tekrar dene' }))

    expect(await screen.findByText('post one')).toBeInTheDocument()
    expect(screen.getByTestId('where')).toHaveTextContent('/gonderi/1')
    expect(screen.queryByText(DOWN)).not.toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'alice' })).toBeInTheDocument()
  })

  it('keeps saying so when the retry fails too, and the button works again', async () => {
    const api = mockApi({ 'POST /api/auth/refresh': networkError })
    renderApp('/')
    await screen.findByText(DOWN)

    await userEvent.click(screen.getByRole('button', { name: 'Tekrar dene' }))
    await vi.waitFor(() => expect(api.count('POST /api/auth/refresh')).toBe(2))
    expect(await screen.findByText(DOWN)).toBeInTheDocument()

    await userEvent.click(screen.getByRole('button', { name: 'Tekrar dene' }))
    await vi.waitFor(() => expect(api.count('POST /api/auth/refresh')).toBe(3))
  })

  it('shows that it is trying again while the retry is on its way', async () => {
    let release: () => void = () => {}
    let first = true
    mockApi({
      'POST /api/auth/refresh': () => {
        if (first) {
          first = false
          return json(503, { error: 'try later' })
        }
        return new Promise<Response>((resolve) => { release = () => resolve(json(200, authBody('tok'))) })
      },
      ...signedInRoutes,
    })
    renderApp('/')
    await screen.findByText(DOWN)

    await userEvent.click(screen.getByRole('button', { name: 'Tekrar dene' }))

    expect(await screen.findByText('Yükleniyor…')).toBeInTheDocument()
    expect(screen.queryByText(DOWN)).not.toBeInTheDocument()
    release()
    expect(await screen.findByText('feed one')).toBeInTheDocument()
  })

  it('lets a retry end up on the sign-in page if the server then says there is no session', async () => {
    let answer = () => json(503, { error: 'try later' })
    mockApi({ 'POST /api/auth/refresh': () => answer() })
    renderApp('/')
    await screen.findByText(DOWN)

    answer = () => json(401, { error: 'invalid credentials' })
    await userEvent.click(screen.getByRole('button', { name: 'Tekrar dene' }))
    expect(await screen.findByRole('heading', { name: 'Giriş yap' })).toBeInTheDocument()
  })
})

describe('the session is restored but the user cannot be loaded', () => {
  it.each([
    ['the network fails', networkError],
    ['the server fails', () => json(500, { error: 'boom' })],
  ])('says the server cannot be reached (not stuck loading) when %s', async (_name, meAnswer) => {
    let working = false
    mockApi({
      'POST /api/auth/refresh': () => json(200, authBody('tok')),
      ...signedInRoutes,
      'GET /api/users/me': () => (working ? json(200, user) : meAnswer()),
    })
    renderApp('/')

    expect(await screen.findByRole('alert')).toHaveTextContent(DOWN)
    expect(screen.queryByText('Yükleniyor…')).not.toBeInTheDocument()

    working = true
    await userEvent.click(screen.getByRole('button', { name: 'Tekrar dene' }))
    expect(await screen.findByText('feed one')).toBeInTheDocument()
  })

  it('treats a refused user right after a good refresh as not signed in', async () => {
    mockApi({
      'POST /api/auth/refresh': () => json(200, authBody('tok')),
      'GET /api/users/me': () => json(401, { error: 'unauthorized' }),
    })
    renderApp('/')
    expect(await screen.findByRole('heading', { name: 'Giriş yap' })).toBeInTheDocument()
  })
})

describe('a server hiccup in the middle of a session', () => {
  it('does not sign the user out when the refresh gets a 503', async () => {
    let refreshes = 0
    mockApi({
      'POST /api/auth/refresh': () => (++refreshes === 1 ? json(200, authBody('tok')) : json(503, { error: 'try later' })),
      ...signedInRoutes,
      'GET /api/feed': () => json(401, { error: 'expired' }),
    })
    renderApp('/')

    expect(await screen.findByText('Gönderiler yüklenemedi.')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'alice' })).toBeInTheDocument()
    expect(screen.queryByText(/Oturumunun süresi doldu/)).not.toBeInTheDocument()
    expect(screen.queryByRole('heading', { name: 'Giriş yap' })).not.toBeInTheDocument()
  })
})
