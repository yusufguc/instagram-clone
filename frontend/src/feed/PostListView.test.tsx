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
