import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { json, mockApi, postFixture } from '../test/mockApi'
import RejectedPage from './RejectedPage'

afterEach(() => vi.unstubAllGlobals())

const renderPage = () => render(<MemoryRouter initialEntries={['/yonetim/reddedilenler']}><RejectedPage /></MemoryRouter>)
const rejected = (id: number, authorUsername: string, caption: string) =>
  postFixture({ id, userId: id + 100, authorUsername, caption, status: 'REJECTED' })
const list = [rejected(9, 'carol', 'newest rejection'), rejected(8, 'dave', 'older rejection')]
const routes = (posts: unknown[] = list) => ({ 'GET /api/admin/moderation/rejected': () => json(200, posts) })
const queryOf = (call: { request: Request }) => new URL(call.request.url).searchParams

describe('RejectedPage', () => {
  it('lists the rejected posts with author, caption and picture, newest first', async () => {
    mockApi(routes())
    renderPage()

    expect(await screen.findByText('newest rejection')).toBeInTheDocument()
    const items = screen.getAllByRole('listitem')
    expect(items[0]).toHaveTextContent('carol')
    expect(items[1]).toHaveTextContent('dave')
    expect(screen.getByRole('link', { name: 'carol' })).toHaveAttribute('href', '/profil/109')
    expect(screen.getByRole('img', { name: /newest rejection/ })).toHaveAttribute('src', expect.stringContaining('.png'))
  })

  it('shows the two admin sections with the current one marked', async () => {
    mockApi(routes())
    renderPage()
    await screen.findByText('newest rejection')
    expect(screen.getByRole('link', { name: 'Reddedilenler' })).toHaveAttribute('href', '/yonetim/reddedilenler')
    expect(screen.getByRole('link', { name: 'Reddedilenler' })).toHaveAttribute('aria-current', 'page')
    expect(screen.getByRole('link', { name: 'Kuyruk' })).toHaveAttribute('href', '/yonetim')
    expect(screen.getByRole('link', { name: 'Kuyruk' })).not.toHaveAttribute('aria-current')
  })

  it('asks for a bounded page', async () => {
    const api = mockApi(routes())
    renderPage()
    await screen.findByText('newest rejection')
    expect(queryOf(api.to('GET /api/admin/moderation/rejected')[0]).get('limit')).toBe('30')
  })

  it('says when nothing was rejected', async () => {
    mockApi(routes([]))
    renderPage()
    expect(await screen.findByText('Reddedilmiş gönderi yok.')).toBeInTheDocument()
  })

  it('shows a refusal when the API says 403', async () => {
    mockApi({ 'GET /api/admin/moderation/rejected': () => json(403, { error: 'Forbidden' }) })
    renderPage()
    expect(await screen.findByText('Bu sayfaya erişim yetkin yok.')).toBeInTheDocument()
  })

  it('shows an error with a retry when loading fails', async () => {
    let fail = true
    mockApi({ 'GET /api/admin/moderation/rejected': () => (fail ? json(500, { error: 'boom' }) : json(200, list)) })
    renderPage()
    expect(await screen.findByText('Reddedilen gönderiler yüklenemedi.')).toBeInTheDocument()
    fail = false
    await userEvent.click(screen.getByRole('button', { name: 'Tekrar dene' }))
    expect(await screen.findByText('newest rejection')).toBeInTheDocument()
  })

  it('keeps the list when a later refetch fails', async () => {
    let fail = false
    const api = mockApi({ 'GET /api/admin/moderation/rejected': () => (fail ? json(500, { error: 'boom' }) : json(200, list)) })
    renderPage()
    const image = await screen.findByRole('img', { name: /newest rejection/ })
    fail = true
    image.dispatchEvent(new Event('error'))
    await vi.waitFor(() => expect(api.count('GET /api/admin/moderation/rejected')).toBe(2))
    await new Promise((resolve) => setTimeout(resolve, 50))
    expect(screen.queryByText('Reddedilen gönderiler yüklenemedi.')).not.toBeInTheDocument()
    expect(screen.getByText('newest rejection')).toBeInTheDocument()
  })

  it('refetches for fresh image links, but not again right away', async () => {
    const api = mockApi(routes())
    renderPage()
    const image = await screen.findByRole('img', { name: /newest rejection/ })
    image.dispatchEvent(new Event('error'))
    await vi.waitFor(() => expect(api.count('GET /api/admin/moderation/rejected')).toBe(2))
    screen.getByRole('img', { name: /newest rejection/ }).dispatchEvent(new Event('error'))
    await new Promise((resolve) => setTimeout(resolve, 50))
    expect(api.count('GET /api/admin/moderation/rejected')).toBe(2)
  })

  describe('paging', () => {
    const many = (from: number, count: number) => Array.from({ length: count }, (_, i) => rejected(from - i, `user${from - i}`, `rej ${from - i}`))

    it('offers no "more" for a short page', async () => {
      mockApi(routes(many(100, 29)))
      renderPage()
      await screen.findByText('rej 100')
      expect(screen.queryByRole('button', { name: 'Daha fazla göster' })).not.toBeInTheDocument()
    })

    it('loads older rejections after the last one shown and appends them', async () => {
      const api = mockApi({
        'GET /api/admin/moderation/rejected': (request) => (new URL(request.url).searchParams.has('before') ? json(200, many(70, 4)) : json(200, many(100, 30))),
      })
      renderPage()
      await screen.findByText('rej 100')
      await userEvent.click(screen.getByRole('button', { name: 'Daha fazla göster' }))

      expect(await screen.findByText('rej 67')).toBeInTheDocument()
      const older = queryOf(api.to('GET /api/admin/moderation/rejected')[1])
      expect(older.get('limit')).toBe('30')
      expect(older.get('before')).toBe('71')
      expect(screen.getAllByRole('listitem')).toHaveLength(34)
      expect(screen.queryByRole('button', { name: 'Daha fazla göster' })).not.toBeInTheDocument()
    })

    it('never lists a post twice even if a page repeats one', async () => {
      mockApi({
        'GET /api/admin/moderation/rejected': (request) => (new URL(request.url).searchParams.has('before')
          ? json(200, [...many(71, 1), ...many(69, 29)]) // 71 is already on screen
          : json(200, many(100, 30))),
      })
      renderPage()
      await screen.findByText('rej 100')
      await userEvent.click(screen.getByRole('button', { name: 'Daha fazla göster' }))

      expect(await screen.findByText('rej 41')).toBeInTheDocument()
      expect(screen.getAllByText('rej 71')).toHaveLength(1)
      expect(screen.getAllByRole('listitem')).toHaveLength(59)
    })

    it('keeps the list and offers a retry when loading more fails', async () => {
      let fail = true
      mockApi({
        'GET /api/admin/moderation/rejected': (request) => (new URL(request.url).searchParams.has('before')
          ? (fail ? json(500, { error: 'boom' }) : json(200, many(70, 1)))
          : json(200, many(100, 30))),
      })
      renderPage()
      await screen.findByText('rej 100')
      await userEvent.click(screen.getByRole('button', { name: 'Daha fazla göster' }))
      expect(await screen.findByText('Daha fazlası yüklenemedi.')).toBeInTheDocument()
      expect(screen.getAllByRole('listitem')).toHaveLength(30)
      fail = false
      await userEvent.click(screen.getByRole('button', { name: 'Tekrar dene' }))
      expect(await screen.findByText('rej 70')).toBeInTheDocument()
    })

    it('a refresh asks for as many posts as are shown, from the top', async () => {
      const api = mockApi({
        'GET /api/admin/moderation/rejected': (request) => {
          const q = new URL(request.url).searchParams
          return q.has('before') ? json(200, many(70, 30)) : json(200, many(100, Number(q.get('limit'))))
        },
      })
      renderPage()
      await screen.findByText('rej 100')
      await userEvent.click(screen.getByRole('button', { name: 'Daha fazla göster' }))
      await vi.waitFor(() => expect(screen.getAllByRole('listitem')).toHaveLength(60))

      screen.getAllByRole('img')[0].dispatchEvent(new Event('error'))
      await vi.waitFor(() => expect(api.count('GET /api/admin/moderation/rejected')).toBe(3))
      const refresh = queryOf(api.to('GET /api/admin/moderation/rejected')[2])
      expect(refresh.get('limit')).toBe('60')
      expect(refresh.has('before')).toBe(false)
    })
  })

  describe('restoring', () => {
    it('asks before publishing and sends nothing until confirmed', async () => {
      const api = mockApi({ ...routes(), 'POST /api/admin/moderation/posts/9/restore': () => json(204) })
      renderPage()
      await userEvent.click(await screen.findByRole('button', { name: 'carol gönderisini yeniden yayınla' }))

      expect(screen.getByText(/herkese açık olarak yayınlanacak ve yazarına bildirim gidecek/)).toBeInTheDocument()
      expect(api.count('POST /api/admin/moderation/posts/9/restore')).toBe(0)
      await userEvent.click(screen.getByRole('button', { name: 'Evet, yayınla' }))

      expect(await screen.findByRole('status')).toHaveTextContent('Gönderi yeniden yayınlandı ve yazarına bildirildi.')
      expect(screen.queryByText('newest rejection')).not.toBeInTheDocument()
      expect(screen.getByText('older rejection')).toBeInTheDocument()
      expect(api.count('POST /api/admin/moderation/posts/9/restore')).toBe(1)
    })

    it('lets the admin back out', async () => {
      const api = mockApi({ ...routes(), 'POST /api/admin/moderation/posts/9/restore': () => json(204) })
      renderPage()
      await userEvent.click(await screen.findByRole('button', { name: 'carol gönderisini yeniden yayınla' }))
      await userEvent.click(screen.getByRole('button', { name: 'Vazgeç' }))

      expect(screen.getByRole('button', { name: 'carol gönderisini yeniden yayınla' })).toBeInTheDocument()
      expect(screen.queryByText(/Emin misin/)).not.toBeInTheDocument()
      expect(api.count('POST /api/admin/moderation/posts/9/restore')).toBe(0)
    })

    it.each([409, 404])('treats a %i as "no longer rejected" and drops the card', async (status) => {
      mockApi({ ...routes(), 'POST /api/admin/moderation/posts/9/restore': () => json(status, { error: 'post is not rejected: 9' }) })
      renderPage()
      await userEvent.click(await screen.findByRole('button', { name: 'carol gönderisini yeniden yayınla' }))
      await userEvent.click(screen.getByRole('button', { name: 'Evet, yayınla' }))

      expect(await screen.findByRole('status')).toHaveTextContent('Bu gönderi artık reddedilmiş durumda değil.')
      expect(screen.queryByText('newest rejection')).not.toBeInTheDocument()
    })

    it('keeps the card and says so when restoring fails', async () => {
      mockApi({ ...routes(), 'POST /api/admin/moderation/posts/9/restore': () => json(500, { error: 'boom' }) })
      renderPage()
      await userEvent.click(await screen.findByRole('button', { name: 'carol gönderisini yeniden yayınla' }))
      await userEvent.click(screen.getByRole('button', { name: 'Evet, yayınla' }))

      expect(await screen.findByRole('alert')).toHaveTextContent('İşlem tamamlanamadı')
      expect(screen.getByText('newest rejection')).toBeInTheDocument()
      expect(screen.getByRole('button', { name: 'Evet, yayınla' })).toBeEnabled()
    })

    it('ignores a second click while the first is in flight', async () => {
      let release: () => void = () => {}
      const api = mockApi({
        ...routes(),
        'POST /api/admin/moderation/posts/9/restore': () => new Promise<Response>((resolve) => { release = () => resolve(json(204)) }),
      })
      renderPage()
      await userEvent.click(await screen.findByRole('button', { name: 'carol gönderisini yeniden yayınla' }))
      const confirm = screen.getByRole('button', { name: 'Evet, yayınla' })
      await userEvent.click(confirm)
      await userEvent.click(confirm)
      expect(confirm).toBeDisabled()
      release()
      await vi.waitFor(() => expect(screen.queryByText('newest rejection')).not.toBeInTheDocument())
      expect(api.count('POST /api/admin/moderation/posts/9/restore')).toBe(1)
    })
  })
})
