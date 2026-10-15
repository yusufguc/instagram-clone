import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { json, mockApi, postFixture } from '../test/mockApi'
import AdminPage from './AdminPage'

afterEach(() => vi.unstubAllGlobals())

const renderPage = () => render(<MemoryRouter><AdminPage /></MemoryRouter>)

const flagged = (id: number, authorUsername: string, caption: string) =>
  postFixture({ id, userId: id + 100, authorUsername, caption, status: 'FLAGGED' })

const queue = [flagged(1, 'carol', 'first in line'), flagged(2, 'dave', 'second in line')]
const routes = (list: unknown[] = queue) => ({ 'GET /api/admin/moderation/flagged': () => json(200, list) })

describe('AdminPage', () => {
  it('lists every flagged post with its author, caption and picture, oldest first', async () => {
    mockApi(routes())
    renderPage()

    expect(await screen.findByText('2 gönderi karar bekliyor (en eskisi üstte).')).toBeInTheDocument()
    const items = screen.getAllByRole('listitem')
    expect(items).toHaveLength(2)
    expect(items[0]).toHaveTextContent('carol')
    expect(items[0]).toHaveTextContent('first in line')
    expect(items[1]).toHaveTextContent('dave')
    expect(screen.getByRole('link', { name: 'carol' })).toHaveAttribute('href', '/profil/101')
    expect(screen.getByRole('img', { name: /first in line/ })).toHaveAttribute('src', expect.stringContaining('1.png'))
  })

  it('asks for a bounded queue', async () => {
    const api = mockApi(routes())
    renderPage()
    await screen.findByText('first in line')
    expect(new URL(api.to('GET /api/admin/moderation/flagged')[0].request.url).searchParams.get('limit')).toBe('50')
  })

  it('says when there is nothing to review', async () => {
    mockApi(routes([]))
    renderPage()
    expect(await screen.findByText('İncelenecek gönderi yok.')).toBeInTheDocument()
    expect(screen.getByText('Bekleyen gönderi yok.')).toBeInTheDocument()
  })

  it('shows a refusal instead of an empty queue when the API says 403', async () => {
    mockApi({ 'GET /api/admin/moderation/flagged': () => json(403, { error: 'Forbidden' }) })
    renderPage()
    expect(await screen.findByText('Bu sayfaya erişim yetkin yok.')).toBeInTheDocument()
    expect(screen.queryByText('İncelenecek gönderi yok.')).not.toBeInTheDocument()
  })

  it('shows an error with a retry when loading fails', async () => {
    let fail = true
    mockApi({ 'GET /api/admin/moderation/flagged': () => (fail ? json(500, { error: 'boom' }) : json(200, queue)) })
    renderPage()
    expect(await screen.findByText('İnceleme kuyruğu yüklenemedi.')).toBeInTheDocument()
    fail = false
    await userEvent.click(screen.getByRole('button', { name: 'Tekrar dene' }))
    expect(await screen.findByText('first in line')).toBeInTheDocument()
  })

  it('refetches once for fresh image links, but not again right away', async () => {
    const api = mockApi(routes())
    renderPage()
    const image = await screen.findByRole('img', { name: /first in line/ })
    image.dispatchEvent(new Event('error'))
    await vi.waitFor(() => expect(api.count('GET /api/admin/moderation/flagged')).toBe(2))

    screen.getByRole('img', { name: /first in line/ }).dispatchEvent(new Event('error'))
    await new Promise((resolve) => setTimeout(resolve, 50))
    expect(api.count('GET /api/admin/moderation/flagged')).toBe(2)
  })

  it('keeps the queue on screen when a later refetch fails', async () => {
    let fail = false
    const api = mockApi({ 'GET /api/admin/moderation/flagged': () => (fail ? json(500, { error: 'boom' }) : json(200, queue)) })
    renderPage()
    const image = await screen.findByRole('img', { name: /first in line/ })

    fail = true
    image.dispatchEvent(new Event('error'))
    await vi.waitFor(() => expect(api.count('GET /api/admin/moderation/flagged')).toBe(2))
    await new Promise((resolve) => setTimeout(resolve, 50))

    expect(screen.queryByText('İnceleme kuyruğu yüklenemedi.')).not.toBeInTheDocument()
    expect(screen.getByText('first in line')).toBeInTheDocument()
  })

  it('tells when the queue was cut off at the limit', async () => {
    const many = Array.from({ length: 50 }, (_, i) => flagged(i + 1, `user${i}`, `caption ${i}`))
    mockApi(routes(many))
    renderPage()
    expect(await screen.findByText(/İlk 50 gönderi gösteriliyor\./)).toBeInTheDocument()
  })

  it('does not claim a cut-off for a short queue', async () => {
    mockApi(routes())
    renderPage()
    await screen.findByText('first in line')
    expect(screen.queryByText(/gösteriliyor/)).not.toBeInTheDocument()
  })

  describe('deciding', () => {
    it('approves one post and removes just that card', async () => {
      const api = mockApi({ ...routes(), 'POST /api/admin/moderation/posts/1/approve': () => json(204) })
      renderPage()
      await userEvent.click(await screen.findByRole('button', { name: 'carol gönderisini yayınla' }))

      expect(await screen.findByRole('status')).toHaveTextContent('Gönderi yayınlandı.')
      expect(screen.queryByText('first in line')).not.toBeInTheDocument()
      expect(screen.getByText('second in line')).toBeInTheDocument()
      expect(screen.getByText('1 gönderi karar bekliyor (en eskisi üstte).')).toBeInTheDocument()
      expect(api.count('POST /api/admin/moderation/posts/1/approve')).toBe(1)
    })

    it('asks before rejecting, and rejecting only happens after the confirmation', async () => {
      const api = mockApi({ ...routes(), 'POST /api/admin/moderation/posts/1/reject': () => json(204) })
      renderPage()
      await userEvent.click(await screen.findByRole('button', { name: 'carol gönderisini reddet' }))

      expect(screen.getByText(/Gönderi kaldırılacak ve yazarına bildirim gidecek/)).toBeInTheDocument()
      expect(api.count('POST /api/admin/moderation/posts/1/reject')).toBe(0)
      await userEvent.click(screen.getByRole('button', { name: 'Evet, reddet' }))

      expect(await screen.findByRole('status')).toHaveTextContent('Gönderi reddedildi ve yazarına bildirildi.')
      expect(screen.queryByText('first in line')).not.toBeInTheDocument()
      expect(api.count('POST /api/admin/moderation/posts/1/reject')).toBe(1)
      expect(api.count('POST /api/admin/moderation/posts/1/approve')).toBe(0)
    })

    it('lets the admin back out of a rejection', async () => {
      const api = mockApi({ ...routes(), 'POST /api/admin/moderation/posts/1/reject': () => json(204) })
      renderPage()
      await userEvent.click(await screen.findByRole('button', { name: 'carol gönderisini reddet' }))
      await userEvent.click(screen.getByRole('button', { name: 'Vazgeç' }))

      expect(screen.getByRole('button', { name: 'carol gönderisini yayınla' })).toBeInTheDocument()
      expect(screen.queryByText(/Emin misin/)).not.toBeInTheDocument()
      expect(api.count('POST /api/admin/moderation/posts/1/reject')).toBe(0)
    })

    it.each([409, 404])('treats a %i as "someone else already decided" and drops the card', async (status) => {
      mockApi({ ...routes(), 'POST /api/admin/moderation/posts/1/approve': () => json(status, { error: 'post is not awaiting review: 1' }) })
      renderPage()
      await userEvent.click(await screen.findByRole('button', { name: 'carol gönderisini yayınla' }))

      expect(await screen.findByRole('status')).toHaveTextContent('Bu gönderi zaten karara bağlanmış.')
      expect(screen.queryByText('first in line')).not.toBeInTheDocument()
    })

    it('keeps the card and says so when deciding fails', async () => {
      mockApi({ ...routes(), 'POST /api/admin/moderation/posts/1/approve': () => json(500, { error: 'boom' }) })
      renderPage()
      await userEvent.click(await screen.findByRole('button', { name: 'carol gönderisini yayınla' }))

      expect(await screen.findByRole('alert')).toHaveTextContent('İşlem tamamlanamadı')
      expect(screen.getByText('first in line')).toBeInTheDocument()
      expect(screen.getByRole('button', { name: 'carol gönderisini yayınla' })).toBeEnabled()
    })

    it('ignores a second click while the first decision is in flight', async () => {
      let release: () => void = () => {}
      const api = mockApi({
        ...routes(),
        'POST /api/admin/moderation/posts/1/approve': () => new Promise<Response>((resolve) => { release = () => resolve(json(204)) }),
      })
      renderPage()
      const approve = await screen.findByRole('button', { name: 'carol gönderisini yayınla' })
      await userEvent.click(approve)
      await userEvent.click(approve)
      expect(approve).toBeDisabled()
      release()
      await vi.waitFor(() => expect(screen.queryByText('first in line')).not.toBeInTheDocument())
      expect(api.count('POST /api/admin/moderation/posts/1/approve')).toBe(1)
    })
  })
})
