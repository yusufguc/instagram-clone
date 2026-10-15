import { fireEvent, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import DiscoverPage from '../pages/DiscoverPage'
import FeedPage from '../pages/FeedPage'
import { json, mockApi, postFixture } from '../test/mockApi'

afterEach(() => {
  vi.unstubAllGlobals()
  vi.useRealTimers()
})

const renderFeed = () => render(<MemoryRouter><FeedPage /></MemoryRouter>)

describe('feed page', () => {
  it('loads the feed with a limit and lists the posts in the order given', async () => {
    const api = mockApi({
      'GET /api/feed': () => json(200, [
        postFixture({ id: 1, caption: 'first one' }),
        postFixture({ id: 2, caption: 'second one' }),
      ]),
    })
    renderFeed()

    expect(screen.getByText('Yükleniyor…')).toBeInTheDocument()
    const cards = await screen.findAllByRole('article')
    expect(cards).toHaveLength(2)
    expect(within(cards[0]).getByText(/first one/)).toBeInTheDocument()
    expect(within(cards[1]).getByText(/second one/)).toBeInTheDocument()
    expect(new URL(api.to('GET /api/feed')[0].request.url).searchParams.get('limit')).toBe('20')
  })

  it('points an empty feed at Keşfet', async () => {
    mockApi({ 'GET /api/feed': () => json(200, []) })
    renderFeed()

    expect(await screen.findByText(/Henüz akışında gönderi yok/)).toBeInTheDocument()
    expect(screen.getByRole('link', { name: /Keşfet'e göz at/ })).toHaveAttribute('href', '/kesfet')
  })

  it('shows an error and recovers when the user retries', async () => {
    const responses = [() => json(500), () => json(200, [postFixture({ caption: 'back again' })])]
    const api = mockApi({ 'GET /api/feed': () => responses.shift()!() })
    renderFeed()

    expect(await screen.findByRole('alert')).toHaveTextContent('Gönderiler yüklenemedi')
    await userEvent.setup().click(screen.getByRole('button', { name: 'Tekrar dene' }))

    expect(await screen.findByText('back again')).toBeInTheDocument()
    expect(api.count('GET /api/feed')).toBe(2)
  })

  it('writes a like into the list: only that post changes', async () => {
    mockApi({
      'GET /api/feed': () => json(200, [
        postFixture({ id: 1, caption: 'first one', likeCount: 3 }),
        postFixture({ id: 2, caption: 'second one', likeCount: 8 }),
      ]),
      'POST /api/posts/1/like': () => json(200, { liked: true, likeCount: 4 }),
    })
    renderFeed()
    const [first, second] = await screen.findAllByRole('article')

    await userEvent.setup().click(within(first).getByRole('button', { name: 'Beğen' }))

    expect(await within(first).findByText('4 beğeni')).toBeInTheDocument()
    expect(within(first).getByRole('button', { name: 'Beğenmekten vazgeç' })).toBeInTheDocument()
    expect(within(second).getByText('8 beğeni')).toBeInTheDocument()
    expect(within(second).getByRole('button', { name: 'Beğen' })).toBeInTheDocument()
  })

  it('refetches when the server disagrees with a like, and shows the server\'s truth', async () => {
    const responses = [
      () => json(200, [postFixture({ likeCount: 3, likedByMe: false })]),
      () => json(200, [postFixture({ likeCount: 5, likedByMe: true })]),
    ]
    mockApi({
      'GET /api/feed': () => responses.shift()!(),
      'POST /api/posts/1/like': () => json(409, { error: 'already liked: 1' }),
    })
    renderFeed()
    await userEvent.setup().click(await screen.findByRole('button', { name: 'Beğen' }))

    expect(await screen.findByText('5 beğeni')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Beğenmekten vazgeç' })).toBeInTheDocument()
  })

  it('refetches once when a signed image link has expired, but not on every broken image', async () => {
    vi.useFakeTimers({ toFake: ['Date'] })
    vi.setSystemTime(new Date('2026-06-15T12:00:00Z'))
    const responses = [
      () => json(200, [postFixture({ imageUrl: 'http://s3/old.png?sig=1' })]),
      () => json(200, [postFixture({ imageUrl: 'http://s3/fresh.png?sig=2' })]),
      () => json(200, [postFixture({ imageUrl: 'http://s3/fresher.png?sig=3' })]),
    ]
    const api = mockApi({ 'GET /api/feed': () => responses.shift()!() })
    renderFeed()

    const image = await screen.findByRole('img', { name: /gönderisi/ })
    fireEvent.error(image)
    await vi.waitFor(() => expect(screen.getByRole('img', { name: /gönderisi/ })).toHaveAttribute('src', expect.stringContaining('fresh.png')))
    expect(api.count('GET /api/feed')).toBe(2)

    fireEvent.error(screen.getByRole('img', { name: /gönderisi/ })) // still inside the 30 s window
    await Promise.resolve()
    expect(api.count('GET /api/feed')).toBe(2)

    vi.setSystemTime(new Date('2026-06-15T12:01:00Z')) // window over
    fireEvent.error(screen.getByRole('img', { name: /gönderisi/ }))
    await vi.waitFor(() => expect(screen.getByRole('img', { name: /gönderisi/ })).toHaveAttribute('src', expect.stringContaining('fresher.png')))
    expect(api.count('GET /api/feed')).toBe(3)
  })

  it('keeps the posts on screen when a background refetch fails', async () => {
    const responses = [() => json(200, [postFixture({ caption: 'still here' })]), () => json(500)]
    const api = mockApi({ 'GET /api/feed': () => responses.shift()!() })
    renderFeed()
    fireEvent.error(await screen.findByRole('img', { name: /gönderisi/ }))

    await vi.waitFor(() => expect(api.count('GET /api/feed')).toBe(2))
    expect(screen.getByText('still here')).toBeInTheDocument()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })
})

describe('discover page', () => {
  it('lists trending posts from the discover endpoint', async () => {
    const api = mockApi({ 'GET /api/discover': () => json(200, [postFixture({ caption: 'trending now' })]) })
    render(<MemoryRouter><DiscoverPage /></MemoryRouter>)

    expect(await screen.findByText('trending now')).toBeInTheDocument()
    expect(api.count('GET /api/discover')).toBe(1)
  })

  it('has its own empty message', async () => {
    mockApi({ 'GET /api/discover': () => json(200, []) })
    render(<MemoryRouter><DiscoverPage /></MemoryRouter>)

    expect(await screen.findByText('Henüz keşfedilecek gönderi yok.')).toBeInTheDocument()
  })
})

// Posts as the feed returns them: newest (highest id) first.
const newestFirst = (from: number, count: number) =>
  Array.from({ length: count }, (_, i) => postFixture({ id: from - i, caption: `post ${from - i}` }))
const queryOf = (call: { request: Request }) => new URL(call.request.url).searchParams

describe('feed paging', () => {
  it('offers no "more" when the first page is not full', async () => {
    mockApi({ 'GET /api/feed': () => json(200, newestFirst(40, 19)) })
    renderFeed()
    await screen.findAllByRole('article')
    expect(screen.queryByRole('button', { name: 'Daha fazla göster' })).not.toBeInTheDocument()
  })

  it('asks for posts older than the last one shown, appends them, and stops when a page is short', async () => {
    const pages = [() => json(200, newestFirst(100, 20)), () => json(200, newestFirst(80, 20)), () => json(200, newestFirst(60, 3))]
    const api = mockApi({ 'GET /api/feed': () => pages.shift()!() })
    renderFeed()
    await screen.findAllByRole('article')

    await userEvent.click(screen.getByRole('button', { name: 'Daha fazla göster' }))
    await vi.waitFor(() => expect(screen.getAllByRole('article')).toHaveLength(40))
    const second = queryOf(api.to('GET /api/feed')[1])
    expect(second.get('limit')).toBe('20')
    expect(second.get('before')).toBe('81') // the last post of the first page
    expect(queryOf(api.to('GET /api/feed')[0]).get('before')).toBeNull()

    await userEvent.click(screen.getByRole('button', { name: 'Daha fazla göster' }))
    await vi.waitFor(() => expect(screen.getAllByRole('article')).toHaveLength(43))
    expect(queryOf(api.to('GET /api/feed')[2]).get('before')).toBe('61')
    expect(screen.queryByRole('button', { name: 'Daha fazla göster' })).not.toBeInTheDocument()
    // the older posts come after the newer ones, in order
    const ids = screen.getAllByRole('article').map((card) => card.textContent?.match(/post (\d+)/)?.[1])
    expect(ids.slice(18, 22)).toEqual(['82', '81', '80', '79'])
  })

  it('never shows the same post twice even if a page repeats one', async () => {
    const pages = [() => json(200, newestFirst(100, 20)), () => json(200, [...newestFirst(81, 1), ...newestFirst(79, 19)])]
    mockApi({ 'GET /api/feed': () => pages.shift()!() })
    renderFeed()
    await screen.findAllByRole('article')
    await userEvent.click(screen.getByRole('button', { name: 'Daha fazla göster' }))

    await vi.waitFor(() => expect(screen.getAllByRole('article')).toHaveLength(39))
    const ids = screen.getAllByRole('article').map((card) => card.textContent?.match(/post (\d+)/)?.[1])
    expect(new Set(ids).size).toBe(ids.length)
  })

  it('keeps the list and offers a retry when loading more fails', async () => {
    let fail = true
    const api = mockApi({
      'GET /api/feed': (request) => (new URL(request.url).searchParams.has('before')
        ? (fail ? json(500, { error: 'boom' }) : json(200, newestFirst(80, 2)))
        : json(200, newestFirst(100, 20))),
    })
    renderFeed()
    await screen.findAllByRole('article')
    await userEvent.click(screen.getByRole('button', { name: 'Daha fazla göster' }))

    expect(await screen.findByRole('alert')).toHaveTextContent('Daha fazlası yüklenemedi.')
    expect(screen.getAllByRole('article')).toHaveLength(20)
    fail = false
    await userEvent.click(screen.getByRole('button', { name: 'Tekrar dene' }))
    await vi.waitFor(() => expect(screen.getAllByRole('article')).toHaveLength(22))
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    expect(api.count('GET /api/feed')).toBe(3)
  })

  it('ignores a second click while the next page is on its way', async () => {
    let release: () => void = () => {}
    const api = mockApi({
      'GET /api/feed': (request) => (new URL(request.url).searchParams.has('before')
        ? new Promise<Response>((resolve) => { release = () => resolve(json(200, newestFirst(80, 20))) })
        : json(200, newestFirst(100, 20))),
    })
    renderFeed()
    await screen.findAllByRole('article')
    const more = screen.getByRole('button', { name: 'Daha fazla göster' })
    await userEvent.click(more)
    expect(await screen.findByRole('button', { name: 'Yükleniyor…' })).toBeDisabled()
    release()
    await vi.waitFor(() => expect(screen.getAllByRole('article')).toHaveLength(40))
    expect(api.to('GET /api/feed').filter((call) => queryOf(call).has('before'))).toHaveLength(1)
  })

  it('a refresh asks for as many posts as are shown, from the top, instead of dropping the extra pages', async () => {
    vi.useFakeTimers({ toFake: ['Date'] })
    vi.setSystemTime(new Date('2026-06-15T12:00:00Z'))
    const api = mockApi({
      'GET /api/feed': (request) => {
        const q = new URL(request.url).searchParams
        if (q.has('before')) return json(200, newestFirst(80, 20))
        return json(200, newestFirst(100, Number(q.get('limit'))))
      },
    })
    renderFeed()
    await screen.findAllByRole('article')
    await userEvent.click(screen.getByRole('button', { name: 'Daha fazla göster' }))
    await vi.waitFor(() => expect(screen.getAllByRole('article')).toHaveLength(40))

    fireEvent.error(screen.getAllByRole('img', { name: /gönderisi/ })[0])
    await vi.waitFor(() => expect(api.count('GET /api/feed')).toBe(3))
    const refresh = queryOf(api.to('GET /api/feed')[2])
    expect(refresh.get('limit')).toBe('40')
    expect(refresh.has('before')).toBe(false)
    await vi.waitFor(() => expect(screen.getAllByRole('article')).toHaveLength(40))
  })

  it('a refresh never asks for more than the API will give', async () => {
    vi.useFakeTimers({ toFake: ['Date'] })
    vi.setSystemTime(new Date('2026-06-15T12:00:00Z'))
    let next = 1000
    const api = mockApi({
      'GET /api/feed': (request) => {
        const q = new URL(request.url).searchParams
        if (q.has('before')) { next -= 20; return json(200, newestFirst(next, 20)) }
        return json(200, newestFirst(1000, Number(q.get('limit'))))
      },
    })
    renderFeed()
    await screen.findAllByRole('article')
    for (let page = 2; page <= 6; page++) {
      await userEvent.click(screen.getByRole('button', { name: 'Daha fazla göster' }))
      await vi.waitFor(() => expect(screen.getAllByRole('article')).toHaveLength(page * 20))
    }

    fireEvent.error(screen.getAllByRole('img', { name: /gönderisi/ })[0])
    await vi.waitFor(() => expect(api.to('GET /api/feed').some((call) => !queryOf(call).has('before') && queryOf(call).get('limit') === '100')).toBe(true))
  })
})

describe('discover paging', () => {
  const renderDiscover = () => render(<MemoryRouter><DiscoverPage /></MemoryRouter>)
  const ranked = (count: number) => Array.from({ length: count }, (_, i) => postFixture({ id: 500 + i, caption: `rank ${i}` }))

  it('asks for a longer list from the top, not for "older" posts', async () => {
    const api = mockApi({ 'GET /api/discover': (request) => json(200, ranked(Number(new URL(request.url).searchParams.get('limit')))) })
    renderDiscover()
    await screen.findAllByRole('article')
    await userEvent.click(screen.getByRole('button', { name: 'Daha fazla göster' }))

    await vi.waitFor(() => expect(screen.getAllByRole('article')).toHaveLength(40))
    const second = queryOf(api.to('GET /api/discover')[1])
    expect(second.get('limit')).toBe('40')
    expect(second.has('before')).toBe(false)
  })

  it('stops offering more when the longer list came back short', async () => {
    mockApi({ 'GET /api/discover': (request) => json(200, ranked(new URL(request.url).searchParams.get('limit') === '20' ? 20 : 27)) })
    renderDiscover()
    await screen.findAllByRole('article')
    await userEvent.click(screen.getByRole('button', { name: 'Daha fazla göster' }))

    await vi.waitFor(() => expect(screen.getAllByRole('article')).toHaveLength(27))
    expect(screen.queryByRole('button', { name: 'Daha fazla göster' })).not.toBeInTheDocument()
  })

  it('stops at the most the API gives (100)', async () => {
    const api = mockApi({ 'GET /api/discover': (request) => json(200, ranked(Number(new URL(request.url).searchParams.get('limit')))) })
    renderDiscover()
    await screen.findAllByRole('article')
    for (const shown of [40, 60, 80, 100]) {
      await userEvent.click(screen.getByRole('button', { name: 'Daha fazla göster' }))
      await vi.waitFor(() => expect(screen.getAllByRole('article')).toHaveLength(shown))
    }

    expect(screen.queryByRole('button', { name: 'Daha fazla göster' })).not.toBeInTheDocument()
    expect(api.to('GET /api/discover').map((call) => queryOf(call).get('limit'))).toEqual(['20', '40', '60', '80', '100'])
  })
})
