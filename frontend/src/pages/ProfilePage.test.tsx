import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { json, mockApi, postFixture, profileFixture } from '../test/mockApi'
import ProfilePage from './ProfilePage'

afterEach(() => vi.unstubAllGlobals())

function renderPage(path = '/profil/2') {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <Routes>
        <Route path="/profil/:id" element={<ProfilePage />} />
      </Routes>
    </MemoryRouter>,
  )
}

const posts = [
  postFixture({ id: 11, caption: 'first', thumbnailUrl: 'http://img/t11.jpg' }),
  postFixture({ id: 12, caption: 'second', thumbnailUrl: 'http://img/t12.jpg' }),
]

const baseRoutes = (profile = profileFixture(), list: unknown[] = posts) => ({
  'GET /api/users/2': () => json(200, profile),
  'GET /api/users/2/posts': () => json(200, list),
})

describe('ProfilePage', () => {
  it('shows who it is, the counts and a grid of thumbnails linking to the posts', async () => {
    mockApi(baseRoutes())
    renderPage()

    expect(await screen.findByRole('heading', { name: 'bob' })).toBeInTheDocument()
    expect(screen.getByText('gönderi').previousSibling).toHaveTextContent('2')
    expect(screen.getByText('takipçi').previousSibling).toHaveTextContent('5')
    expect(screen.getByText('takip').previousSibling).toHaveTextContent('3')
    const link = screen.getByRole('link', { name: 'Gönderi: first' })
    expect(link).toHaveAttribute('href', '/gonderi/11')
    expect(link.querySelector('img')).toHaveAttribute('src', 'http://img/t11.jpg')
    expect(screen.getByRole('link', { name: 'Gönderi: second' })).toHaveAttribute('href', '/gonderi/12')
  })

  it('says when there are no posts yet', async () => {
    mockApi(baseRoutes(profileFixture({ postCount: 0 }), []))
    renderPage()
    expect(await screen.findByText('Henüz gönderi yok.')).toBeInTheDocument()
  })

  it('shows a private profile as locked instead of an empty grid', async () => {
    mockApi(baseRoutes(profileFixture({ privateAccount: true, canViewPosts: false, postCount: 0 }), []))
    renderPage()
    expect(await screen.findByText(/Bu hesap gizli\. Gönderileri görmek için/)).toBeInTheDocument()
    expect(screen.queryByText('Henüz gönderi yok.')).not.toBeInTheDocument()
  })

  it('still shows how many posts a locked profile has', async () => {
    mockApi(baseRoutes(profileFixture({ privateAccount: true, canViewPosts: false, postCount: 4 }), []))
    renderPage()
    await screen.findByText(/Bu hesap gizli\./)
    expect(screen.getByText('gönderi').previousSibling).toHaveTextContent('4')
  })

  it('links the follower and following counts to their lists', async () => {
    mockApi(baseRoutes(profileFixture({ id: 2 })))
    renderPage()
    await screen.findByRole('heading', { name: 'bob' })
    expect(screen.getByRole('link', { name: /5\s*takipçi/ })).toHaveAttribute('href', '/profil/2/takipciler')
    expect(screen.getByRole('link', { name: /3\s*takip$/ })).toHaveAttribute('href', '/profil/2/takip-edilenler')
  })

  it('marks a private account in the header', async () => {
    mockApi(baseRoutes(profileFixture({ privateAccount: true })))
    renderPage()
    expect(await screen.findByText('Gizli hesap')).toBeInTheDocument()
  })

  it('treats an unknown user as not found', async () => {
    mockApi({
      'GET /api/users/2': () => json(404, { error: 'user not found: 2' }),
      'GET /api/users/2/posts': () => json(404, { error: 'user not found: 2' }),
    })
    renderPage()
    expect(await screen.findByText('Kullanıcı bulunamadı.')).toBeInTheDocument()
  })

  it('treats a profile whose posts come back 404 as not found', async () => {
    mockApi({
      'GET /api/users/2': () => json(200, profileFixture()),
      'GET /api/users/2/posts': () => json(404, { error: 'user not found: 2' }),
    })
    renderPage()
    expect(await screen.findByText('Kullanıcı bulunamadı.')).toBeInTheDocument()
  })

  it('keeps showing the profile when a later refetch fails', async () => {
    let fail = false
    const api = mockApi({
      'GET /api/users/2': () => (fail ? json(500, { error: 'boom' }) : json(200, profileFixture())),
      'GET /api/users/2/posts': () => json(200, posts),
      'POST /api/users/2/follow': () => {
        fail = true
        return json(201, { id: 1, followerId: 1, followeeId: 2, status: 'ACCEPTED' })
      },
    })
    renderPage()
    await userEvent.click(await screen.findByRole('button', { name: 'Takip et' }))
    await vi.waitFor(() => expect(api.count('GET /api/users/2')).toBe(2))

    expect(screen.queryByText('Profil yüklenemedi.')).not.toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'bob' })).toBeInTheDocument()
  })

  it('treats a nonsense id as not found without calling the API', async () => {
    const api = mockApi({})
    renderPage('/profil/abc')
    expect(await screen.findByText('Kullanıcı bulunamadı.')).toBeInTheDocument()
    expect(api.calls).toHaveLength(0)
  })

  it('shows an error with a retry when loading fails', async () => {
    let fail = true
    mockApi({
      'GET /api/users/2': () => (fail ? json(500, { error: 'boom' }) : json(200, profileFixture())),
      'GET /api/users/2/posts': () => json(200, []),
    })
    renderPage()
    expect(await screen.findByText('Profil yüklenemedi.')).toBeInTheDocument()
    fail = false
    await userEvent.click(screen.getByRole('button', { name: 'Tekrar dene' }))
    expect(await screen.findByRole('heading', { name: 'bob' })).toBeInTheDocument()
  })

  it('refetches for fresh thumbnails when one fails, but not again right away', async () => {
    const api = mockApi(baseRoutes())
    const { container } = renderPage()
    await screen.findByRole('heading', { name: 'bob' })
    const image = container.querySelector('img')!
    image.dispatchEvent(new Event('error'))
    await vi.waitFor(() => expect(api.count('GET /api/users/2')).toBe(2))

    container.querySelector('img')!.dispatchEvent(new Event('error'))
    await new Promise((resolve) => setTimeout(resolve, 50))
    expect(api.count('GET /api/users/2')).toBe(2)
  })

  describe('following someone else', () => {
    it('sends a follow and then shows the new relationship from the server', async () => {
      let relationship = 'NONE'
      const api = mockApi({
        'GET /api/users/2': () => json(200, profileFixture({ relationship })),
        'GET /api/users/2/posts': () => json(200, posts),
        'POST /api/users/2/follow': () => {
          relationship = 'FOLLOWING'
          return json(201, { id: 1, followerId: 1, followeeId: 2, status: 'ACCEPTED' })
        },
      })
      renderPage()
      await userEvent.click(await screen.findByRole('button', { name: 'Takip et' }))

      expect(await screen.findByRole('button', { name: 'Takipten çık' })).toBeInTheDocument()
      expect(api.count('POST /api/users/2/follow')).toBe(1)
      expect(api.count('GET /api/users/2')).toBe(2)
    })

    it('shows a sent request as waiting and lets it be withdrawn', async () => {
      let relationship = 'REQUESTED'
      const api = mockApi({
        'GET /api/users/2': () => json(200, profileFixture({ relationship, privateAccount: true, canViewPosts: false })),
        'GET /api/users/2/posts': () => json(200, []),
        'DELETE /api/users/2/follow': () => {
          relationship = 'NONE'
          return json(204)
        },
      })
      renderPage()
      expect(await screen.findByText('İstek gönderildi')).toBeInTheDocument()
      await userEvent.click(screen.getByRole('button', { name: 'İsteği geri çek' }))

      expect(await screen.findByRole('button', { name: 'Takip et' })).toBeInTheDocument()
      expect(screen.queryByText('İstek gönderildi')).not.toBeInTheDocument()
      expect(api.count('DELETE /api/users/2/follow')).toBe(1)
    })

    it('unfollows and drops the access that came with it', async () => {
      let relationship = 'FOLLOWING'
      mockApi({
        'GET /api/users/2': () => json(200, profileFixture(relationship === 'FOLLOWING'
          ? { relationship, privateAccount: true }
          : { relationship, privateAccount: true, canViewPosts: false })),
        'GET /api/users/2/posts': () => json(200, relationship === 'FOLLOWING' ? posts : []),
        'DELETE /api/users/2/follow': () => {
          relationship = 'NONE'
          return json(204)
        },
      })
      renderPage()
      await screen.findByRole('link', { name: 'Gönderi: first' })
      await userEvent.click(screen.getByRole('button', { name: 'Takipten çık' }))

      expect(await screen.findByText(/Bu hesap gizli\./)).toBeInTheDocument()
      expect(screen.queryByRole('link', { name: 'Gönderi: first' })).not.toBeInTheDocument()
    })

    it('syncs with the server when it says the follow already exists (409)', async () => {
      let relationship = 'NONE'
      mockApi({
        'GET /api/users/2': () => json(200, profileFixture({ relationship })),
        'GET /api/users/2/posts': () => json(200, posts),
        'POST /api/users/2/follow': () => {
          relationship = 'FOLLOWING' // followed from another tab meanwhile
          return json(409, { error: 'already following or requested: 2' })
        },
      })
      renderPage()
      await userEvent.click(await screen.findByRole('button', { name: 'Takip et' }))
      expect(await screen.findByRole('button', { name: 'Takipten çık' })).toBeInTheDocument()
    })

    it('says so and changes nothing when the request fails', async () => {
      const api = mockApi({
        ...baseRoutes(),
        'POST /api/users/2/follow': () => json(500, { error: 'boom' }),
      })
      renderPage()
      await userEvent.click(await screen.findByRole('button', { name: 'Takip et' }))

      expect(await screen.findByRole('alert')).toHaveTextContent('İşlem tamamlanamadı')
      expect(screen.getByRole('button', { name: 'Takip et' })).toBeEnabled()
      expect(api.count('GET /api/users/2')).toBe(1)
    })

    it('ignores a second click while the first is still in flight', async () => {
      let release: () => void = () => {}
      const api = mockApi({
        ...baseRoutes(),
        'POST /api/users/2/follow': () => new Promise<Response>((resolve) => {
          release = () => resolve(json(201, { id: 1, followerId: 1, followeeId: 2, status: 'ACCEPTED' }))
        }),
      })
      renderPage()
      const button = await screen.findByRole('button', { name: 'Takip et' })
      await userEvent.click(button)
      await userEvent.click(button)
      expect(button).toBeDisabled()
      release()
      await vi.waitFor(() => expect(api.count('GET /api/users/2')).toBe(2))
      expect(api.count('POST /api/users/2/follow')).toBe(1)
    })

    it('offers no follow button on your own profile', async () => {
      mockApi(baseRoutes(profileFixture({ relationship: 'SELF' })))
      renderPage()
      await screen.findByRole('heading', { name: 'bob' })
      expect(screen.queryByRole('button', { name: /Takip/ })).not.toBeInTheDocument()
      expect(screen.getByRole('switch', { name: 'Gizli hesap' })).toBeInTheDocument()
    })
  })

  describe('privacy switch on your own profile', () => {
    const own = (overrides = {}) => baseRoutes(profileFixture({ relationship: 'SELF', ...overrides }))

    it('turns private on and reflects the answer', async () => {
      const api = mockApi({
        ...own(),
        'PATCH /api/users/me/privacy': () => json(200, { id: 2, username: 'bob', email: 'b@x.com', privateAccount: true, createdAt: '2026-01-01T00:00:00Z' }),
      })
      renderPage()
      const toggle = await screen.findByRole('switch', { name: 'Gizli hesap' })
      expect(toggle).toHaveAttribute('aria-checked', 'false')
      await userEvent.click(toggle)

      await vi.waitFor(() => expect(toggle).toHaveAttribute('aria-checked', 'true'))
      expect(await api.to('PATCH /api/users/me/privacy')[0].request.json()).toEqual({ privateAccount: true })
      expect(screen.getByText('Gizli hesap', { selector: 'p' })).toBeInTheDocument()
    })

    it('turns it back off', async () => {
      const api = mockApi({
        ...own({ privateAccount: true }),
        'PATCH /api/users/me/privacy': () => json(200, { id: 2, username: 'bob', email: 'b@x.com', privateAccount: false, createdAt: '2026-01-01T00:00:00Z' }),
      })
      renderPage()
      const toggle = await screen.findByRole('switch', { name: 'Gizli hesap' })
      await userEvent.click(toggle)
      await vi.waitFor(() => expect(toggle).toHaveAttribute('aria-checked', 'false'))
      expect(await api.to('PATCH /api/users/me/privacy')[0].request.json()).toEqual({ privateAccount: false })
    })

    it('keeps the old setting and says so when saving fails', async () => {
      mockApi({
        ...own(),
        'PATCH /api/users/me/privacy': () => json(500, { error: 'boom' }),
      })
      renderPage()
      const toggle = await screen.findByRole('switch', { name: 'Gizli hesap' })
      await userEvent.click(toggle)

      expect(await screen.findByRole('alert')).toHaveTextContent('Ayar kaydedilemedi')
      expect(toggle).toHaveAttribute('aria-checked', 'false')
    })
  })

  describe('paging the grid', () => {
    const grid = (from: number, count: number) =>
      Array.from({ length: count }, (_, i) => postFixture({ id: from - i, caption: `g${from - i}`, thumbnailUrl: `http://img/t${from - i}.jpg` }))

    it('offers no "more" for a short grid', async () => {
      mockApi(baseRoutes(profileFixture(), grid(100, 29)))
      renderPage()
      await screen.findAllByRole('link', { name: /Gönderi:/ })
      expect(screen.queryByRole('button', { name: 'Daha fazla göster' })).not.toBeInTheDocument()
    })

    it('loads older posts after the last one shown and appends them', async () => {
      const api = mockApi({
        'GET /api/users/2': () => json(200, profileFixture({ postCount: 35 })),
        'GET /api/users/2/posts': (request) => (new URL(request.url).searchParams.has('before') ? json(200, grid(70, 5)) : json(200, grid(100, 30))),
      })
      renderPage()
      await screen.findAllByRole('link', { name: /Gönderi:/ })
      await userEvent.click(screen.getByRole('button', { name: 'Daha fazla göster' }))

      await vi.waitFor(() => expect(screen.getAllByRole('link', { name: /Gönderi:/ })).toHaveLength(35))
      const older = new URL(api.to('GET /api/users/2/posts')[1].request.url).searchParams
      expect(older.get('limit')).toBe('30')
      expect(older.get('before')).toBe('71')
      expect(screen.queryByRole('button', { name: 'Daha fazla göster' })).not.toBeInTheDocument()
    })

    it('keeps the grid and offers a retry when loading more fails', async () => {
      let fail = true
      mockApi({
        'GET /api/users/2': () => json(200, profileFixture()),
        'GET /api/users/2/posts': (request) => (new URL(request.url).searchParams.has('before')
          ? (fail ? json(500, { error: 'boom' }) : json(200, grid(70, 2)))
          : json(200, grid(100, 30))),
      })
      renderPage()
      await screen.findAllByRole('link', { name: /Gönderi:/ })
      await userEvent.click(screen.getByRole('button', { name: 'Daha fazla göster' }))

      expect(await screen.findByText('Daha fazlası yüklenemedi.')).toBeInTheDocument()
      expect(screen.getAllByRole('link', { name: /Gönderi:/ })).toHaveLength(30)
      fail = false
      await userEvent.click(screen.getByRole('button', { name: 'Tekrar dene' }))
      await vi.waitFor(() => expect(screen.getAllByRole('link', { name: /Gönderi:/ })).toHaveLength(32))
    })

    it('a refetch keeps the extra pages by asking for as many posts as are shown', async () => {
      const api = mockApi({
        'GET /api/users/2': () => json(200, profileFixture()),
        'GET /api/users/2/posts': (request) => {
          const q = new URL(request.url).searchParams
          return q.has('before') ? json(200, grid(70, 30)) : json(200, grid(100, Number(q.get('limit'))))
        },
      })
      const { container } = renderPage()
      await screen.findAllByRole('link', { name: /Gönderi:/ })
      await userEvent.click(screen.getByRole('button', { name: 'Daha fazla göster' }))
      await vi.waitFor(() => expect(screen.getAllByRole('link', { name: /Gönderi:/ })).toHaveLength(60))

      container.querySelector('img')!.dispatchEvent(new Event('error'))
      await vi.waitFor(() => expect(api.count('GET /api/users/2/posts')).toBe(3))
      const refresh = new URL(api.to('GET /api/users/2/posts')[2].request.url).searchParams
      expect(refresh.get('limit')).toBe('60')
      expect(refresh.has('before')).toBe(false)
    })

    it('a locked profile never offers more', async () => {
      mockApi(baseRoutes(profileFixture({ privateAccount: true, canViewPosts: false, postCount: 90 }), []))
      renderPage()
      await screen.findByText(/Bu hesap gizli\./)
      expect(screen.queryByRole('button', { name: 'Daha fazla göster' })).not.toBeInTheDocument()
    })
  })
})
