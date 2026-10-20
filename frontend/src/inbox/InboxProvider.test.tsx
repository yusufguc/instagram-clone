import { act, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, useNavigate } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { AuthContext, type AuthContextValue } from '../auth/auth-context'
import { json, mockApi, user } from '../test/mockApi'
import { InboxProvider } from './InboxProvider'
import { useInbox } from './useInbox'

beforeEach(() => vi.useFakeTimers({ shouldAdvanceTime: true }))
afterEach(() => {
  vi.useRealTimers()
  vi.unstubAllGlobals()
})

const noop = async () => {}
const authenticated: AuthContextValue = { state: { status: 'authenticated', user }, login: noop, register: noop, logout: noop, retry: () => {} }
const anonymous: AuthContextValue = { ...authenticated, state: { status: 'anonymous' } }

function Probe() {
  const { total, refresh } = useInbox()
  const navigate = useNavigate()
  return (
    <div>
      <p data-testid="total">{total}</p>
      <button type="button" onClick={refresh}>refresh</button>
      <button type="button" onClick={() => void navigate('/elsewhere')}>go</button>
    </div>
  )
}

function renderInbox(auth = authenticated) {
  return render(
    <AuthContext.Provider value={auth}>
      <MemoryRouter>
        <InboxProvider><Probe /></InboxProvider>
      </MemoryRouter>
    </AuthContext.Provider>,
  )
}

const counts = (unread: number, requests: number) => ({
  'GET /api/notifications/unread-count': () => json(200, { count: unread }),
  'GET /api/follow-requests/count': () => json(200, { count: requests }),
})

describe('InboxProvider', () => {
  it('adds unread notifications and waiting follow requests', async () => {
    mockApi(counts(3, 2))
    renderInbox()
    await vi.waitFor(() => expect(screen.getByTestId('total')).toHaveTextContent('5'))
  })

  it('asks the server again on every page change', async () => {
    let unread = 1
    const api = mockApi({ ...counts(0, 0), 'GET /api/notifications/unread-count': () => json(200, { count: unread }) })
    renderInbox()
    await vi.waitFor(() => expect(screen.getByTestId('total')).toHaveTextContent('1'))

    unread = 4
    await userEvent.click(screen.getByRole('button', { name: 'go' }))
    await vi.waitFor(() => expect(screen.getByTestId('total')).toHaveTextContent('4'))
    expect(api.count('GET /api/notifications/unread-count')).toBe(2)
  })

  it('polls once a minute', async () => {
    const api = mockApi(counts(0, 0))
    renderInbox()
    await vi.waitFor(() => expect(api.count('GET /api/notifications/unread-count')).toBe(1))

    await act(() => vi.advanceTimersByTimeAsync(59_000))
    expect(api.count('GET /api/notifications/unread-count')).toBe(1)
    await act(() => vi.advanceTimersByTimeAsync(2_000))
    expect(api.count('GET /api/notifications/unread-count')).toBe(2)
  })

  it('refreshes when the tab regains focus', async () => {
    const api = mockApi(counts(0, 0))
    renderInbox()
    await vi.waitFor(() => expect(api.count('GET /api/notifications/unread-count')).toBe(1))

    act(() => { window.dispatchEvent(new Event('focus')) })
    await vi.waitFor(() => expect(api.count('GET /api/notifications/unread-count')).toBe(2))
  })

  it('refreshes on demand', async () => {
    const api = mockApi(counts(0, 0))
    renderInbox()
    await vi.waitFor(() => expect(api.count('GET /api/follow-requests/count')).toBe(1))
    await userEvent.click(screen.getByRole('button', { name: 'refresh' }))
    await vi.waitFor(() => expect(api.count('GET /api/follow-requests/count')).toBe(2))
  })

  it('keeps the previous number when a refresh fails', async () => {
    let fail = false
    mockApi({
      'GET /api/notifications/unread-count': () => (fail ? json(500, { error: 'boom' }) : json(200, { count: 2 })),
      'GET /api/follow-requests/count': () => json(200, { count: 1 }),
    })
    renderInbox()
    await vi.waitFor(() => expect(screen.getByTestId('total')).toHaveTextContent('3'))

    fail = true
    await userEvent.click(screen.getByRole('button', { name: 'refresh' }))
    await new Promise((resolve) => setTimeout(resolve, 50))
    expect(screen.getByTestId('total')).toHaveTextContent('3')
  })

  it('asks for nothing and shows zero when nobody is signed in', async () => {
    const api = mockApi(counts(9, 9))
    renderInbox(anonymous)
    await act(() => vi.advanceTimersByTimeAsync(61_000))
    expect(api.calls).toHaveLength(0)
    expect(screen.getByTestId('total')).toHaveTextContent('0')
  })

  it('drops the number when the user signs out', async () => {
    mockApi(counts(3, 2))
    const view = renderInbox()
    await vi.waitFor(() => expect(screen.getByTestId('total')).toHaveTextContent('5'))

    view.rerender(
      <AuthContext.Provider value={anonymous}>
        <MemoryRouter>
          <InboxProvider><Probe /></InboxProvider>
        </MemoryRouter>
      </AuthContext.Provider>,
    )
    expect(screen.getByTestId('total')).toHaveTextContent('0')
  })

  it('stops polling and listening once it is gone', async () => {
    const api = mockApi(counts(0, 0))
    const { unmount } = renderInbox()
    await vi.waitFor(() => expect(api.count('GET /api/notifications/unread-count')).toBe(1))
    unmount()

    await act(() => vi.advanceTimersByTimeAsync(120_000))
    window.dispatchEvent(new Event('focus'))
    await new Promise((resolve) => setTimeout(resolve, 20))
    expect(api.count('GET /api/notifications/unread-count')).toBe(1)
  })
})
