import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { AuthContext, type AuthContextValue } from '../auth/auth-context'
import { InboxProvider } from '../inbox/InboxProvider'
import { followRequestFixture, json, mockApi, notificationFixture, user } from '../test/mockApi'
import NotificationsPage from './NotificationsPage'

afterEach(() => vi.unstubAllGlobals())

const noop = async () => {}
const auth: AuthContextValue = { state: { status: 'authenticated', user }, login: noop, register: noop, logout: noop, retry: () => {} }

function renderPage() {
  return render(
    <AuthContext.Provider value={auth}>
      <MemoryRouter initialEntries={['/bildirimler']}>
        <InboxProvider>
          <Routes>
            <Route path="/bildirimler" element={<NotificationsPage />} />
            <Route path="/gonderi/:id" element={<p>gönderi sayfası</p>} />
            <Route path="/profil/:id" element={<p>profil sayfası</p>} />
          </Routes>
        </InboxProvider>
      </MemoryRouter>
    </AuthContext.Provider>,
  )
}

type Routes = Record<string, (request: Request) => Response | Promise<Response>>
const base = (notifications: unknown[] = [], requests: unknown[] = []): Routes => ({
  'GET /api/notifications': () => json(200, notifications),
  'GET /api/follow-requests': () => json(200, requests),
  'GET /api/notifications/unread-count': () => json(200, { count: 0 }),
  'GET /api/follow-requests/count': () => json(200, { count: 0 }),
})

describe('NotificationsPage', () => {
  it('words every kind of notification in Turkish and links it to where it belongs', async () => {
    mockApi(base([
      notificationFixture({ id: 1, type: 'FOLLOW', actorUserId: 7, actorUsername: 'dave', postId: undefined }),
      notificationFixture({ id: 5, type: 'FOLLOW_ACCEPTED', actorUserId: 8, actorUsername: 'gina', postId: undefined }),
      notificationFixture({ id: 2, type: 'LIKE', actorUsername: 'erin', postId: 11 }),
      notificationFixture({ id: 3, type: 'COMMENT', actorUsername: 'frank', postId: 12 }),
      notificationFixture({ id: 4, type: 'POST_REJECTED', actorUserId: undefined, actorUsername: undefined, postId: 13 }),
      notificationFixture({ id: 6, type: 'POST_RESTORED', actorUserId: undefined, actorUsername: undefined, postId: 14 }),
    ]))
    renderPage()

    expect(await screen.findByRole('link', { name: /dave seni takip etmeye başladı\./ })).toHaveAttribute('href', '/profil/7')
    expect(screen.getByRole('link', { name: /gina takip isteğini kabul etti\./ })).toHaveAttribute('href', '/profil/8')
    expect(screen.getByRole('link', { name: /erin gönderini beğendi\./ })).toHaveAttribute('href', '/gonderi/11')
    expect(screen.getByRole('link', { name: /frank gönderine yorum yaptı\./ })).toHaveAttribute('href', '/gonderi/12')
    expect(screen.getByRole('link', { name: /topluluk kurallarına uymadığı için reddedildi/ })).toHaveAttribute('href', '/gonderi/13')
    expect(screen.getByRole('link', { name: /Gönderin yeniden incelendi ve yayınlandı\./ })).toHaveAttribute('href', '/gonderi/14')
  })

  it('marks only the unread ones as unread', async () => {
    mockApi(base([
      notificationFixture({ id: 1, read: false, actorUsername: 'erin' }),
      notificationFixture({ id: 2, read: true, actorUsername: 'frank' }),
    ]))
    renderPage()
    expect(await screen.findByRole('link', { name: /Okunmadı: erin/ })).toBeInTheDocument()
    expect(screen.getByRole('link', { name: /frank/ })).not.toHaveTextContent('Okunmadı')
  })

  it('asks for a bounded number of notifications', async () => {
    const api = mockApi(base([notificationFixture()]))
    renderPage()
    await screen.findByRole('link', { name: /gönderini beğendi/ })
    expect(new URL(api.to('GET /api/notifications')[0].request.url).searchParams.get('limit')).toBe('50')
  })

  it('says when there is nothing yet', async () => {
    mockApi(base())
    renderPage()
    expect(await screen.findByText('Henüz bildirimin yok.')).toBeInTheDocument()
    expect(screen.queryByText('Takip istekleri')).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Tümünü okundu say' })).not.toBeInTheDocument()
  })

  it('opening an unread notification marks it read, refreshes the badge and goes there', async () => {
    const api = mockApi({
      ...base([notificationFixture({ id: 4, postId: 11 })]),
      'POST /api/notifications/4/read': () => json(204),
    })
    renderPage()
    await userEvent.click(await screen.findByRole('link', { name: /gönderini beğendi/ }))

    expect(await screen.findByText('gönderi sayfası')).toBeInTheDocument()
    expect(api.count('POST /api/notifications/4/read')).toBe(1)
    // the badge asked again (once on arrival, again after the page changed and after the mark)
    expect(api.count('GET /api/notifications/unread-count')).toBeGreaterThanOrEqual(2)
  })

  it('does not call the server for a notification that is already read', async () => {
    const api = mockApi(base([notificationFixture({ id: 4, read: true, postId: 11 })]))
    renderPage()
    await userEvent.click(await screen.findByRole('link', { name: /gönderini beğendi/ }))
    expect(await screen.findByText('gönderi sayfası')).toBeInTheDocument()
    expect(api.count('POST /api/notifications/4/read')).toBe(0)
  })

  it('still takes you there when marking it read fails', async () => {
    mockApi({
      ...base([notificationFixture({ id: 4, postId: 11 })]),
      'POST /api/notifications/4/read': () => json(500, { error: 'boom' }),
    })
    renderPage()
    await userEvent.click(await screen.findByRole('link', { name: /gönderini beğendi/ }))
    expect(await screen.findByText('gönderi sayfası')).toBeInTheDocument()
  })

  it('does not treat a failed mark-read as success (no badge refresh for it)', async () => {
    const api = mockApi({
      ...base([notificationFixture({ id: 4, postId: 11 })]),
      'POST /api/notifications/4/read': () => json(500, { error: 'boom' }),
    })
    renderPage()
    await userEvent.click(await screen.findByRole('link', { name: /gönderini beğendi/ }))
    await screen.findByText('gönderi sayfası')
    await new Promise((resolve) => setTimeout(resolve, 100))
    // one refresh on arrival here and one for the page change; none for the failed mark
    expect(api.count('GET /api/notifications/unread-count')).toBe(2)
  })

  describe('mark all read', () => {
    const two = [notificationFixture({ id: 1, actorUsername: 'erin' }), notificationFixture({ id: 2, actorUsername: 'frank' })]

    it('marks every row read and drops the button', async () => {
      const api = mockApi({ ...base(two), 'POST /api/notifications/read-all': () => json(204) })
      renderPage()
      await userEvent.click(await screen.findByRole('button', { name: 'Tümünü okundu say' }))

      await vi.waitFor(() => expect(screen.queryByRole('button', { name: 'Tümünü okundu say' })).not.toBeInTheDocument())
      expect(screen.queryByText(/Okunmadı/)).not.toBeInTheDocument()
      expect(api.count('POST /api/notifications/read-all')).toBe(1)
      await vi.waitFor(() => expect(api.count('GET /api/notifications/unread-count')).toBe(2)) // arrival + after read-all
    })

    it('puts everything back and says so when it fails', async () => {
      mockApi({ ...base(two), 'POST /api/notifications/read-all': () => json(500, { error: 'boom' }) })
      renderPage()
      await userEvent.click(await screen.findByRole('button', { name: 'Tümünü okundu say' }))

      expect(await screen.findByRole('alert')).toHaveTextContent('okundu olarak işaretlenemedi')
      expect(screen.getAllByText(/Okunmadı/)).toHaveLength(2)
      expect(screen.getByRole('button', { name: 'Tümünü okundu say' })).toBeInTheDocument()
    })
  })

  describe('follow requests', () => {
    const requests = [followRequestFixture({ id: 5, followerId: 3, followerUsername: 'carol' }), followRequestFixture({ id: 6, followerId: 4, followerUsername: 'dan' })]

    it('lists who wants to follow, linking to their profile', async () => {
      mockApi(base([], requests))
      renderPage()
      const section = within(await screen.findByRole('region', { name: 'Takip istekleri' }))
      expect(section.getByRole('link', { name: 'carol' })).toHaveAttribute('href', '/profil/3')
      expect(section.getByRole('link', { name: 'dan' })).toHaveAttribute('href', '/profil/4')
    })

    it('approves one request, removes just that row and refreshes the badge', async () => {
      const api = mockApi({
        ...base([], requests),
        'POST /api/follow-requests/5/approve': () => json(200, { id: 5, followerId: 3, followeeId: 1, status: 'ACCEPTED' }),
      })
      renderPage()
      await userEvent.click(await screen.findByRole('button', { name: 'carol isteğini onayla' }))

      await vi.waitFor(() => expect(screen.queryByRole('link', { name: 'carol' })).not.toBeInTheDocument())
      expect(screen.getByRole('link', { name: 'dan' })).toBeInTheDocument()
      expect(api.count('POST /api/follow-requests/5/approve')).toBe(1)
      expect(api.count('POST /api/follow-requests/5/reject')).toBe(0)
      await vi.waitFor(() => expect(api.count('GET /api/follow-requests/count')).toBe(2)) // arrival + after answering
    })

    it('rejects a request', async () => {
      const api = mockApi({ ...base([], requests), 'POST /api/follow-requests/6/reject': () => json(204) })
      renderPage()
      await userEvent.click(await screen.findByRole('button', { name: 'dan isteğini reddet' }))

      await vi.waitFor(() => expect(screen.queryByRole('link', { name: 'dan' })).not.toBeInTheDocument())
      expect(api.count('POST /api/follow-requests/6/reject')).toBe(1)
      expect(screen.getByRole('link', { name: 'carol' })).toBeInTheDocument()
    })

    it('hides the section once the last request is answered', async () => {
      mockApi({ ...base([], [requests[0]]), 'POST /api/follow-requests/5/approve': () => json(200, { id: 5, followerId: 3, followeeId: 1, status: 'ACCEPTED' }) })
      renderPage()
      await userEvent.click(await screen.findByRole('button', { name: 'carol isteğini onayla' }))
      await vi.waitFor(() => expect(screen.queryByText('Takip istekleri')).not.toBeInTheDocument())
    })

    it('treats an already-gone request (404) as answered', async () => {
      mockApi({ ...base([], [requests[0]]), 'POST /api/follow-requests/5/approve': () => json(404, { error: 'follow request not found: 5' }) })
      renderPage()
      await userEvent.click(await screen.findByRole('button', { name: 'carol isteğini onayla' }))
      await vi.waitFor(() => expect(screen.queryByRole('link', { name: 'carol' })).not.toBeInTheDocument())
    })

    it('keeps the request and says so when answering fails', async () => {
      mockApi({ ...base([], requests), 'POST /api/follow-requests/5/approve': () => json(500, { error: 'boom' }) })
      renderPage()
      await userEvent.click(await screen.findByRole('button', { name: 'carol isteğini onayla' }))

      expect(await screen.findByRole('alert')).toHaveTextContent('İşlem tamamlanamadı')
      expect(screen.getByRole('link', { name: 'carol' })).toBeInTheDocument()
      expect(screen.getByRole('button', { name: 'carol isteğini onayla' })).toBeEnabled()
    })

    it('ignores a second click while the first answer is in flight', async () => {
      let release: () => void = () => {}
      const api = mockApi({
        ...base([], [requests[0]]),
        'POST /api/follow-requests/5/approve': () => new Promise<Response>((resolve) => {
          release = () => resolve(json(200, { id: 5, followerId: 3, followeeId: 1, status: 'ACCEPTED' }))
        }),
      })
      renderPage()
      const approve = await screen.findByRole('button', { name: 'carol isteğini onayla' })
      await userEvent.click(approve)
      await userEvent.click(approve)
      expect(approve).toBeDisabled()
      release()
      await vi.waitFor(() => expect(screen.queryByRole('link', { name: 'carol' })).not.toBeInTheDocument())
      expect(api.count('POST /api/follow-requests/5/approve')).toBe(1)
    })
  })

  it('shows an error with a retry when loading fails', async () => {
    let fail = true
    mockApi({ ...base([notificationFixture()]), 'GET /api/notifications': () => (fail ? json(500, { error: 'boom' }) : json(200, [notificationFixture()])) })
    renderPage()
    expect(await screen.findByText('Bildirimler yüklenemedi.')).toBeInTheDocument()

    fail = false
    await userEvent.click(screen.getByRole('button', { name: 'Tekrar dene' }))
    expect(await screen.findByRole('link', { name: /gönderini beğendi/ })).toBeInTheDocument()
  })

  describe('paging', () => {
    const many = (from: number, count: number) =>
      Array.from({ length: count }, (_, i) => notificationFixture({ id: from - i, actorUsername: `fan${from - i}`, read: true }))

    it('offers no "more" for a short list', async () => {
      mockApi(base(many(100, 49)))
      renderPage()
      await screen.findByRole('link', { name: /fan100/ })
      expect(screen.queryByRole('button', { name: 'Daha fazla göster' })).not.toBeInTheDocument()
    })

    it('loads older notifications after the last one shown, once, and appends them', async () => {
      const api = mockApi({
        ...base(),
        'GET /api/notifications': (request) => (new URL(request.url).searchParams.has('before') ? json(200, many(50, 4)) : json(200, many(100, 50))),
      })
      renderPage()
      await screen.findByRole('link', { name: /fan100/ })
      await userEvent.click(screen.getByRole('button', { name: 'Daha fazla göster' }))

      expect(await screen.findByRole('link', { name: /fan47/ })).toBeInTheDocument()
      const older = new URL(api.to('GET /api/notifications')[1].request.url).searchParams
      expect(older.get('limit')).toBe('50')
      expect(older.get('before')).toBe('51')
      expect(screen.queryByRole('button', { name: 'Daha fazla göster' })).not.toBeInTheDocument()
      expect(screen.getByRole('link', { name: /fan100/ })).toBeInTheDocument()
    })

    it('never lists a notification twice even if a page repeats one', async () => {
      mockApi({
        ...base(),
        'GET /api/notifications': (request) => (new URL(request.url).searchParams.has('before')
          ? json(200, [...many(51, 1), ...many(49, 2)]) // 51 is already on screen
          : json(200, many(100, 50))),
      })
      renderPage()
      await screen.findByRole('link', { name: /fan100/ })
      await userEvent.click(screen.getByRole('button', { name: 'Daha fazla göster' }))

      expect(await screen.findByRole('link', { name: /fan48/ })).toBeInTheDocument()
      expect(screen.getAllByRole('link', { name: /fan51 / })).toHaveLength(1)
      expect(screen.getAllByRole('link', { name: /fan49 / })).toHaveLength(1)
    })

    it('keeps the list and offers a retry when loading more fails', async () => {
      let fail = true
      mockApi({
        ...base(),
        'GET /api/notifications': (request) => (new URL(request.url).searchParams.has('before')
          ? (fail ? json(500, { error: 'boom' }) : json(200, many(50, 1)))
          : json(200, many(100, 50))),
      })
      renderPage()
      await screen.findByRole('link', { name: /fan100/ })
      await userEvent.click(screen.getByRole('button', { name: 'Daha fazla göster' }))

      expect(await screen.findByText('Daha fazlası yüklenemedi.')).toBeInTheDocument()
      expect(screen.getByRole('link', { name: /fan100/ })).toBeInTheDocument()
      fail = false
      await userEvent.click(screen.getByRole('button', { name: 'Tekrar dene' }))
      expect(await screen.findByRole('link', { name: /fan50/ })).toBeInTheDocument()
    })
  })
})
