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

  it.each(['PENDING', 'FLAGGED', 'REJECTED'])('offers no comment box on the author\'s own %s post, and says why', async (status) => {
    mockApi({
      'GET /api/posts/1': () => json(200, postFixture({ status })),
      'GET /api/posts/1/comments': () => json(200, []),
    })
    renderPage()
    await screen.findByText('a day at the lake')
    expect(screen.queryByLabelText('Yorum yaz')).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Gönder' })).not.toBeInTheDocument()
    expect(screen.getByText('Gönderi yayınlanana kadar yorum yapılamaz.')).toBeInTheDocument()
  })

  it('says the post cannot take comments (not that the text is the wrong length) when the server refuses for another reason', async () => {
    mockApi({
      ...okRoutes([]),
      'POST /api/posts/1/comments': () => json(400, { error: 'post is not published: 1' }),
    })
    renderPage()
    await screen.findByText('Henüz yorum yok. İlk yorumu sen yaz.')
    await userEvent.type(screen.getByLabelText('Yorum yaz'), 'merhaba')
    await userEvent.click(screen.getByRole('button', { name: 'Gönder' }))

    expect(await screen.findByRole('alert')).toHaveTextContent('Bu gönderiye şu an yorum yapılamıyor.')
    expect(screen.getByLabelText('Yorum yaz')).toHaveValue('merhaba')
  })

  it('still explains a real length problem when the server reports one on the comment field', async () => {
    mockApi({
      ...okRoutes([]),
      'POST /api/posts/1/comments': () => json(400, { body: 'boyut 1 ile 2200 arasında olmalı' }),
    })
    renderPage()
    await screen.findByText('Henüz yorum yok. İlk yorumu sen yaz.')
    await userEvent.type(screen.getByLabelText('Yorum yaz'), 'merhaba')
    await userEvent.click(screen.getByRole('button', { name: 'Gönder' }))

    expect(await screen.findByRole('alert')).toHaveTextContent('Yorum 1-2200 karakter olmalı.')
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

  describe('older comments', () => {
    // comments as the API returns a page: oldest first within the page
    const page = (from: number, to: number) => Array.from({ length: to - from + 1 }, (_, i) => comment(from + i, `user${from + i}`, `body ${from + i}`))
    const queryOf = (call: { request: Request }) => new URL(call.request.url).searchParams
    const commentRoutes = (handler: (q: URLSearchParams) => Response) => ({
      'GET /api/posts/1': () => json(200, postFixture({ commentCount: 60 })),
      'GET /api/posts/1/comments': (request: Request) => handler(new URL(request.url).searchParams),
    })
    const listed = () => within(screen.getByRole('region', { name: 'Yorumlar' })).getAllByRole('listitem').map((li) => li.querySelector('a')?.textContent?.replace('user', ''))

    it('asks for the newest page of comments only', async () => {
      const api = mockApi(commentRoutes(() => json(200, page(41, 60))))
      renderPage()
      await screen.findByText('body 60')
      expect(queryOf(api.to('GET /api/posts/1/comments')[0]).get('limit')).toBe('20')
      expect(queryOf(api.to('GET /api/posts/1/comments')[0]).has('before')).toBe(false)
    })

    it('offers no "earlier" for a short thread', async () => {
      mockApi(commentRoutes(() => json(200, page(1, 19))))
      renderPage()
      await screen.findByText('body 19')
      expect(screen.queryByRole('button', { name: 'Önceki yorumları göster' })).not.toBeInTheDocument()
    })

    it('puts earlier comments above the shown ones, in order, until a page comes back short', async () => {
      const api = mockApi(commentRoutes((q) => (q.has('before') ? json(200, page(35, 40).slice(-6)) : json(200, page(41, 60)))))
      renderPage()
      await screen.findByText('body 60')
      await userEvent.click(screen.getByRole('button', { name: 'Önceki yorumları göster' }))

      await screen.findByText('body 35')
      expect(listed()).toEqual([...Array.from({ length: 6 }, (_, i) => String(35 + i)), ...Array.from({ length: 20 }, (_, i) => String(41 + i))])
      const older = queryOf(api.to('GET /api/posts/1/comments')[1])
      expect(older.get('limit')).toBe('20')
      expect(older.get('before')).toBe('41') // the oldest comment on screen
      expect(screen.queryByRole('button', { name: 'Önceki yorumları göster' })).not.toBeInTheDocument()
    })

    it('keeps offering earlier comments while pages come back full', async () => {
      const pages = [() => json(200, page(41, 60)), () => json(200, page(21, 40))]
      mockApi(commentRoutes(() => pages.shift()!()))
      renderPage()
      await screen.findByText('body 60')
      await userEvent.click(screen.getByRole('button', { name: 'Önceki yorumları göster' }))
      await screen.findByText('body 21')
      expect(screen.getByRole('button', { name: 'Önceki yorumları göster' })).toBeInTheDocument()
    })

    it('never lists a comment twice even if a page repeats one', async () => {
      mockApi(commentRoutes((q) => (q.has('before') ? json(200, [...page(41, 41), ...page(22, 40)]) : json(200, page(41, 60)))))
      renderPage()
      await screen.findByText('body 60')
      await userEvent.click(screen.getByRole('button', { name: 'Önceki yorumları göster' }))
      await screen.findByText('body 22')
      expect(screen.getAllByText('body 41')).toHaveLength(1)
      expect(listed().length).toBe(39)
    })

    it('keeps what is shown and offers a retry when loading earlier comments fails', async () => {
      let fail = true
      mockApi(commentRoutes((q) => (q.has('before') ? (fail ? json(500, { error: 'boom' }) : json(200, page(40, 40))) : json(200, page(41, 60)))))
      renderPage()
      await screen.findByText('body 60')
      await userEvent.click(screen.getByRole('button', { name: 'Önceki yorumları göster' }))

      expect(await screen.findByText('Daha fazlası yüklenemedi.')).toBeInTheDocument()
      expect(listed()).toHaveLength(20)
      fail = false
      await userEvent.click(screen.getByRole('button', { name: 'Tekrar dene' }))
      expect(await screen.findByText('body 40')).toBeInTheDocument()
    })

    it('ignores a second click while the earlier comments are on their way', async () => {
      let release: () => void = () => {}
      const api = mockApi(commentRoutes((q) => q.has('before') ? (new Promise<Response>((resolve) => { release = () => resolve(json(200, page(21, 40))) }) as unknown as Response) : json(200, page(41, 60))))
      renderPage()
      await screen.findByText('body 60')
      await userEvent.click(screen.getByRole('button', { name: 'Önceki yorumları göster' }))
      expect(await screen.findByRole('button', { name: 'Yükleniyor…' })).toBeDisabled()
      release()
      await screen.findByText('body 21')
      expect(api.to('GET /api/posts/1/comments').filter((call) => queryOf(call).has('before'))).toHaveLength(1)
    })

    it('a comment you write goes to the bottom and the earlier ones stay where they are', async () => {
      mockApi({
        ...commentRoutes((q) => (q.has('before') ? json(200, page(21, 40)) : json(200, page(41, 60)))),
        'POST /api/posts/1/comments': () => json(201, comment(61, 'alice', 'body 61')),
      })
      renderPage()
      await screen.findByText('body 60')
      await userEvent.click(screen.getByRole('button', { name: 'Önceki yorumları göster' }))
      await screen.findByText('body 21')

      await userEvent.type(screen.getByLabelText('Yorum yaz'), 'body 61')
      await userEvent.click(screen.getByRole('button', { name: 'Gönder' }))
      await screen.findAllByText('body 61')
      const shown = listed()
      expect(shown[0]).toBe('21')
      expect(shown[shown.length - 1]).toBe('alice') // the comment just written, last
      expect(shown).toHaveLength(41)
    })

    it('a refetch never asks for more comments than the API will give', async () => {
      let oldest = 381 // the first comment of the newest page
      const api = mockApi({
        ...commentRoutes((q) => {
          if (q.has('before')) { oldest -= 20; return json(200, page(oldest, oldest + 19)) }
          return json(200, page(381, 400))
        }),
        'POST /api/posts/1/comments': () => json(201, comment(401, 'alice', 'body 401')),
      })
      renderPage()
      await screen.findByText('body 400')
      for (let pageNo = 2; pageNo <= 5; pageNo++) {
        await userEvent.click(screen.getByRole('button', { name: 'Önceki yorumları göster' }))
        await vi.waitFor(() => expect(listed()).toHaveLength(pageNo * 20))
      }
      await userEvent.type(screen.getByLabelText('Yorum yaz'), 'body 401')
      await userEvent.click(screen.getByRole('button', { name: 'Gönder' }))
      await vi.waitFor(() => expect(listed()).toHaveLength(101))

      screen.getByRole('img', { name: /a day at the lake/ }).dispatchEvent(new Event('error'))
      await vi.waitFor(() => expect(api.to('GET /api/posts/1/comments').some((call) => !queryOf(call).has('before') && queryOf(call).get('limit') === '100')).toBe(true))
    })

    it('a refetch asks for as many comments as are shown, from the top, keeping the older ones', async () => {
      const api = mockApi(commentRoutes((q) => {
        if (q.has('before')) return json(200, page(21, 40))
        return json(200, page(61 - Number(q.get('limit')), 60))
      }))
      renderPage()
      await screen.findByText('body 60')
      await userEvent.click(screen.getByRole('button', { name: 'Önceki yorumları göster' }))
      await screen.findByText('body 21')

      screen.getByRole('img', { name: /a day at the lake/ }).dispatchEvent(new Event('error'))
      await vi.waitFor(() => expect(api.count('GET /api/posts/1/comments')).toBe(3))
      const refresh = queryOf(api.to('GET /api/posts/1/comments')[2])
      expect(refresh.get('limit')).toBe('40')
      expect(refresh.has('before')).toBe(false)
      await vi.waitFor(() => expect(listed()).toHaveLength(40))
      expect(listed()[0]).toBe('21')
    })
  })
})
