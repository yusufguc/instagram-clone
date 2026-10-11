import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { json, mockApi, postFixture } from '../test/mockApi'
import PostDetailPage from './PostDetailPage'

afterEach(() => vi.unstubAllGlobals())

const comment = (id: number, authorUsername: string, body: string) => ({
  id, postId: 1, userId: id, authorUsername, body, createdAt: '2026-01-01T00:00:00Z',
})

function renderPage(path = '/gonderi/1') {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <Routes>
        <Route path="/gonderi/:id" element={<PostDetailPage />} />
        <Route path="/" element={<p>akış sayfası</p>} />
      </Routes>
    </MemoryRouter>,
  )
}

const okRoutes = (comments = [comment(1, 'carol', 'harika!'), comment(2, 'dave', 'güzel')]) => ({
  'GET /api/posts/1': () => json(200, postFixture({ commentCount: comments.length })),
  'GET /api/posts/1/comments': () => json(200, comments),
})

describe('PostDetailPage', () => {
  it('shows the post and every comment with its author', async () => {
    mockApi(okRoutes())
    renderPage()

    expect(await screen.findByText('a day at the lake')).toBeInTheDocument()
    const list = within(screen.getByRole('region', { name: 'Yorumlar' }))
    expect(list.getByText('carol')).toBeInTheDocument()
    expect(list.getByText('harika!')).toBeInTheDocument()
    expect(list.getByText('dave')).toBeInTheDocument()
    expect(list.getByText('güzel')).toBeInTheDocument()
  })

  it('links each comment author to their profile', async () => {
    mockApi(okRoutes())
    renderPage()
    await screen.findByText('harika!')
    const list = within(screen.getByRole('region', { name: 'Yorumlar' }))
    expect(list.getByRole('link', { name: 'carol' })).toHaveAttribute('href', '/profil/1')
    expect(list.getByRole('link', { name: 'dave' })).toHaveAttribute('href', '/profil/2')
  })

  it('invites the first comment when there are none', async () => {
    mockApi(okRoutes([]))
    renderPage()
    expect(await screen.findByText('Henüz yorum yok. İlk yorumu sen yaz.')).toBeInTheDocument()
  })

  it('treats a missing or hidden post as not found', async () => {
    mockApi({
      'GET /api/posts/1': () => json(404, { error: 'post not found: 1' }),
      'GET /api/posts/1/comments': () => json(404, { error: 'post not found: 1' }),
    })
    renderPage()
    expect(await screen.findByText('Gönderi bulunamadı.')).toBeInTheDocument()
  })

  it('treats a post whose comments are hidden as not found', async () => {
    mockApi({
      'GET /api/posts/1': () => json(200, postFixture()),
      'GET /api/posts/1/comments': () => json(404, { error: 'post not found: 1' }),
    })
    renderPage()
    expect(await screen.findByText('Gönderi bulunamadı.')).toBeInTheDocument()
  })

  it('treats a nonsense id as not found without calling the API', async () => {
    const api = mockApi({})
    renderPage('/gonderi/abc')
    expect(await screen.findByText('Gönderi bulunamadı.')).toBeInTheDocument()
    expect(api.calls).toHaveLength(0)
  })

  it('shows an error with a retry when loading fails', async () => {
    let fail = true
    mockApi({
      'GET /api/posts/1': () => (fail ? json(500, { error: 'boom' }) : json(200, postFixture())),
      'GET /api/posts/1/comments': () => json(200, []),
    })
    renderPage()
    expect(await screen.findByText('Gönderi yüklenemedi.')).toBeInTheDocument()

    fail = false
    await userEvent.click(screen.getByRole('button', { name: 'Tekrar dene' }))
    expect(await screen.findByText('a day at the lake')).toBeInTheDocument()
  })

  it('adds a posted comment to the list and bumps the count, clearing the box', async () => {
    const api = mockApi({
      ...okRoutes([comment(1, 'carol', 'harika!')]),
      'POST /api/posts/1/comments': () => json(201, comment(9, 'alice', 'ben de')),
    })
    renderPage()
    await screen.findByText('harika!')
    expect(screen.getByText('1 yorum')).toBeInTheDocument()

    const box = screen.getByLabelText('Yorum yaz')
    await userEvent.type(box, '  ben de  ')
    await userEvent.click(screen.getByRole('button', { name: 'Gönder' }))

    const list = within(screen.getByRole('region', { name: 'Yorumlar' }))
    expect(await list.findByText('ben de')).toBeInTheDocument()
    expect(list.getByText('alice')).toBeInTheDocument()
    expect(screen.getByText('2 yorum')).toBeInTheDocument()
    expect(box).toHaveValue('')
    expect(within(screen.getByRole('region', { name: 'Yorumlar' })).getAllByRole('listitem').map((li) => li.textContent))
      .toEqual([expect.stringContaining('harika!'), expect.stringContaining('ben de')])
    expect(await api.to('POST /api/posts/1/comments')[0].request.json()).toEqual({ body: 'ben de' })
  })

  it('does not send an empty or blank comment', async () => {
    const api = mockApi(okRoutes([]))
    renderPage()
    await screen.findByText('Henüz yorum yok. İlk yorumu sen yaz.')
    const send = screen.getByRole('button', { name: 'Gönder' })
    expect(send).toBeDisabled()
    await userEvent.type(screen.getByLabelText('Yorum yaz'), '   ')
    expect(send).toBeDisabled()
    expect(api.count('POST /api/posts/1/comments')).toBe(0)
  })

  it('keeps the typed text and says so when the comment fails', async () => {
    mockApi({
      ...okRoutes([]),
      'POST /api/posts/1/comments': () => json(500, { error: 'boom' }),
    })
    renderPage()
    await screen.findByText('Henüz yorum yok. İlk yorumu sen yaz.')
    await userEvent.type(screen.getByLabelText('Yorum yaz'), 'merhaba')
    await userEvent.click(screen.getByRole('button', { name: 'Gönder' }))

    expect(await screen.findByRole('alert')).toHaveTextContent('Yorum gönderilemedi')
    expect(screen.getByLabelText('Yorum yaz')).toHaveValue('merhaba')
    expect(screen.queryByText('1 yorum')).not.toBeInTheDocument()
  })

  it('refetches for fresh image links, but not again right away', async () => {
    const api = mockApi(okRoutes([]))
    renderPage()
    const image = await screen.findByRole('img', { name: /a day at the lake/ })
    image.dispatchEvent(new Event('error'))
    await vi.waitFor(() => expect(api.count('GET /api/posts/1')).toBe(2))

    image.dispatchEvent(new Event('error'))
    await new Promise((resolve) => setTimeout(resolve, 50))
    expect(api.count('GET /api/posts/1')).toBe(2)
  })
})
