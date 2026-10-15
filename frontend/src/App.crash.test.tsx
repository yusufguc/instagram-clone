import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import App from './App'
import { AuthProvider } from './auth/AuthProvider'
import { setAccessToken } from './auth/session'
import { authBody, json, mockApi, user } from './test/mockApi'

// A page that crashes while rendering; every other page is the real one.
vi.mock('./pages/FeedPage', () => ({
  default: () => {
    throw new Error('feed crashed')
  },
}))

let consoleError: ReturnType<typeof vi.spyOn>
beforeEach(() => {
  consoleError = vi.spyOn(console, 'error').mockImplementation(() => {})
})
afterEach(() => {
  consoleError.mockRestore()
  setAccessToken(null)
  vi.unstubAllGlobals()
})

describe('a page that crashes', () => {
  it('leaves the header working, and leaving the page recovers the app', async () => {
    mockApi({
      'POST /api/auth/refresh': () => json(200, authBody('tok')),
      'GET /api/users/me': () => json(200, user),
      'GET /api/notifications/unread-count': () => json(200, { count: 0 }),
      'GET /api/follow-requests/count': () => json(200, { count: 0 }),
      'GET /api/discover': () => json(200, []),
    })
    render(<MemoryRouter initialEntries={['/']}><AuthProvider><App /></AuthProvider></MemoryRouter>)

    expect(await screen.findByRole('alert')).toHaveTextContent('Bir şeyler ters gitti.')
    expect(screen.getByRole('heading', { name: 'InstaKlon' })).toBeInTheDocument()

    await userEvent.click(screen.getByRole('link', { name: 'Keşfet' }))
    expect(await screen.findByText('Henüz keşfedilecek gönderi yok.')).toBeInTheDocument()
    expect(screen.queryByText('Bir şeyler ters gitti. Sayfayı yenilemeyi dene.')).not.toBeInTheDocument()
  })
})
