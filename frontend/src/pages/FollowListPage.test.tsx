import { act, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { Link, MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { json, mockApi, profileFixture } from '../test/mockApi'
import FollowListPage from './FollowListPage'

beforeEach(() => vi.useFakeTimers({ shouldAdvanceTime: true }))
afterEach(() => {
  vi.useRealTimers()
  vi.unstubAllGlobals()
})

// A row of the list; followId is the follow (the paging cursor), id the user.
const entry = (followId: number, username: string, privateAccount = false) => ({
  id: followId + 1000, username, privateAccount, createdAt: '2026-01-01T00:00:00Z', followId,
})
const many = (from: number, count: number) => Array.from({ length: count }, (_, i) => entry(from - i, `u${from - i}`))
const people = [entry(7, 'zeynep'), entry(6, 'mehmet', true), entry(5, 'Ayşe')]

function renderPage(kind: 'followers' | 'following', path = `/profil/2/${kind === 'followers' ? 'takipciler' : 'takip-edilenler'}`) {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <Routes>
        <Route path="/profil/:id/takipciler" element={<FollowListPage kind="followers" />} />
        <Route path="/profil/:id/takip-edilenler" element={<FollowListPage kind="following" />} />
      </Routes>
    </MemoryRouter>,
  )
}

const queryOf = (call: { request: Request }) => new URL(call.request.url).searchParams
const settle = () => act(() => vi.advanceTimersByTimeAsync(300))
const owner = () => ({ 'GET /api/users/2': () => json(200, profileFixture()) })
const followers = (handler: (q: URLSearchParams) => Response | Promise<Response>) => ({
  ...owner(),
  'GET /api/users/2/followers': (request: Request) => handler(new URL(request.url).searchParams),
})

describe('FollowListPage', () => {
  it('lists followers, each linking to a profile, marking private accounts', async () => {
    mockApi(followers(() => json(200, people)))
    renderPage('followers')

    expect(await screen.findByRole('heading', { name: 'Takipçiler' })).toBeInTheDocument()
    expect(await screen.findByRole('link', { name: 'zeynep' })).toHaveAttribute('href', '/profil/1007')
    expect(screen.getByRole('link', { name: /mehmet/ })).toHaveTextContent('Gizli hesap')
    expect(screen.getByRole('link', { name: 'Ayşe' })).toBeInTheDocument()
    expect(await screen.findByRole('link', { name: /← bob/ })).toHaveAttribute('href', '/profil/2')
  })

  it('asks the following endpoint for the following list', async () => {
    const api = mockApi({
      ...owner(),
      'GET /api/users/2/following': () => json(200, [entry(3, 'can')]),
    })
    renderPage('following')

    expect(await screen.findByRole('heading', { name: 'Takip edilenler' })).toBeInTheDocument()
    expect(await screen.findByRole('link', { name: 'can' })).toBeInTheDocument()
    expect(api.count('GET /api/users/2/following')).toBe(1)
    expect(api.count('GET /api/users/2/followers')).toBe(0)
  })

  it('first asks for one bounded page with no cursor and no search', async () => {
    const api = mockApi(followers(() => json(200, people)))
    renderPage('followers')
    await screen.findByRole('link', { name: 'zeynep' })
    const first = queryOf(api.to('GET /api/users/2/followers')[0])
    expect(first.get('limit')).toBe('30')
    expect(first.has('before')).toBe(false)
    expect(first.has('q')).toBe(false)
  })

  describe('searching the list', () => {
    it('asks the server, once, after a pause in typing, and replaces the list with the matches', async () => {
      const api = mockApi(followers((q) => json(200, q.get('q') === 'ay' ? [entry(5, 'Ayşe')] : people)))
      renderPage('followers')
      await screen.findByRole('link', { name: 'zeynep' })

      await userEvent.type(screen.getByLabelText('Listede ara'), 'ay')
      expect(api.count('GET /api/users/2/followers')).toBe(1) // typing alone asks nothing
      await settle()

      await vi.waitFor(() => expect(screen.queryByRole('link', { name: 'zeynep' })).not.toBeInTheDocument())
      expect(screen.getByRole('link', { name: 'Ayşe' })).toBeInTheDocument()
      expect(api.count('GET /api/users/2/followers')).toBe(2)
      expect(queryOf(api.to('GET /api/users/2/followers')[1]).get('q')).toBe('ay')
      expect(queryOf(api.to('GET /api/users/2/followers')[1]).has('before')).toBe(false)
    })

    it('sends the text trimmed, and goes back to the whole list when the box is cleared', async () => {
      const api = mockApi(followers((q) => json(200, q.has('q') ? [entry(5, 'Ayşe')] : people)))
      renderPage('followers')
      await screen.findByRole('link', { name: 'zeynep' })
      await userEvent.type(screen.getByLabelText('Listede ara'), '  ay  ')
      await settle()
      await vi.waitFor(() => expect(api.count('GET /api/users/2/followers')).toBe(2))
      expect(queryOf(api.to('GET /api/users/2/followers')[1]).get('q')).toBe('ay')

      await userEvent.clear(screen.getByLabelText('Listede ara'))
      await settle()
      expect(await screen.findByRole('link', { name: 'zeynep' })).toBeInTheDocument()
      expect(queryOf(api.to('GET /api/users/2/followers')[2]).has('q')).toBe(false)
    })

    it('does not show the old list while a new search is on its way', async () => {
      let release: () => void = () => {}
      mockApi(followers((q) => (q.has('q')
        ? new Promise<Response>((resolve) => { release = () => resolve(json(200, [entry(5, 'Ayşe')])) })
        : json(200, people))))
      renderPage('followers')
      await screen.findByRole('link', { name: 'zeynep' })
      await userEvent.type(screen.getByLabelText('Listede ara'), 'ay')
      await settle()

      expect(await screen.findByText('Aranıyor…')).toBeInTheDocument()
      expect(screen.queryByRole('link', { name: 'zeynep' })).not.toBeInTheDocument()
      release()
      expect(await screen.findByRole('link', { name: 'Ayşe' })).toBeInTheDocument()
      expect(screen.getByLabelText('Listede ara')).toHaveValue('ay') // the box was never replaced under the user's hands
    })

    it('never lets the answer to an older search replace a newer one', async () => {
      const slow: Array<() => void> = []
      mockApi(followers((q) => {
        if (q.get('q') === 'a') return new Promise<Response>((resolve) => slow.push(() => resolve(json(200, [entry(1, 'old-result')]))))
        if (q.get('q') === 'ab') return json(200, [entry(2, 'new-result')])
        return json(200, people)
      }))
      renderPage('followers')
      await screen.findByRole('link', { name: 'zeynep' })
      await userEvent.type(screen.getByLabelText('Listede ara'), 'a')
      await settle()
      await userEvent.type(screen.getByLabelText('Listede ara'), 'b')
      await settle()
      expect(await screen.findByRole('link', { name: 'new-result' })).toBeInTheDocument()

      await act(async () => slow.forEach((release) => release()))
      expect(screen.queryByRole('link', { name: 'old-result' })).not.toBeInTheDocument()
      expect(screen.getByRole('link', { name: 'new-result' })).toBeInTheDocument()
    })

    it('says so when nobody matches', async () => {
      mockApi(followers((q) => json(200, q.has('q') ? [] : people)))
      renderPage('followers')
      await screen.findByRole('link', { name: 'zeynep' })
      await userEvent.type(screen.getByLabelText('Listede ara'), 'zzz')
      await settle()
      expect(await screen.findByText('Eşleşen kullanıcı yok.')).toBeInTheDocument()
    })

    it('has no search box for an empty list, and says the list is empty', async () => {
      mockApi(followers(() => json(200, [])))
      renderPage('followers')
      expect(await screen.findByText('Henüz takipçi yok.')).toBeInTheDocument()
      expect(screen.queryByLabelText('Listede ara')).not.toBeInTheDocument()
    })

    it('says the following list is empty in its own words', async () => {
      mockApi({ ...owner(), 'GET /api/users/2/following': () => json(200, []) })
      renderPage('following')
      expect(await screen.findByText('Henüz kimseyi takip etmiyor.')).toBeInTheDocument()
    })

    it('keeps the search box when a search finds nothing, so the user can try again', async () => {
      mockApi(followers((q) => json(200, q.has('q') ? [] : people)))
      renderPage('followers')
      await screen.findByRole('link', { name: 'zeynep' })
      await userEvent.type(screen.getByLabelText('Listede ara'), 'zzz')
      await settle()
      await screen.findByText('Eşleşen kullanıcı yok.')
      expect(screen.getByLabelText('Listede ara')).toBeInTheDocument()
    })
  })

  describe('paging', () => {
    it('offers no "more" for a short page', async () => {
      mockApi(followers(() => json(200, many(100, 29))))
      renderPage('followers')
      await screen.findByRole('link', { name: 'u100' })
      expect(screen.queryByRole('button', { name: 'Daha fazla göster' })).not.toBeInTheDocument()
    })

    it('asks for follows older than the last one shown, appends them, and stops on a short page', async () => {
      const api = mockApi(followers((q) => json(200, q.has('before') ? many(70, 4) : many(100, 30))))
      renderPage('followers')
      await screen.findByRole('link', { name: 'u100' })
      await userEvent.click(screen.getByRole('button', { name: 'Daha fazla göster' }))

      expect(await screen.findByRole('link', { name: 'u67' })).toBeInTheDocument()
      const older = queryOf(api.to('GET /api/users/2/followers')[1])
      expect(older.get('limit')).toBe('30')
      expect(older.get('before')).toBe('71') // the followId of the last row of the first page
      expect(screen.getAllByRole('listitem')).toHaveLength(34)
      expect(screen.queryByRole('button', { name: 'Daha fazla göster' })).not.toBeInTheDocument()
    })

    it('keeps the search when loading more, so the next page is of the matches', async () => {
      const api = mockApi(followers((q) => json(200, q.has('before') ? many(70, 2) : many(100, 30))))
      renderPage('followers')
      await screen.findByRole('link', { name: 'u100' })
      await userEvent.type(screen.getByLabelText('Listede ara'), 'u')
      await settle()
      await vi.waitFor(() => expect(api.count('GET /api/users/2/followers')).toBe(2))
      await screen.findByRole('link', { name: 'u100' })
      await userEvent.click(screen.getByRole('button', { name: 'Daha fazla göster' }))

      await vi.waitFor(() => expect(api.count('GET /api/users/2/followers')).toBe(3))
      const older = queryOf(api.to('GET /api/users/2/followers')[2])
      expect(older.get('q')).toBe('u')
      expect(older.get('before')).toBe('71')
    })

    it('never lists a follower twice even if a page repeats one', async () => {
      mockApi(followers((q) => json(200, q.has('before') ? [...many(71, 1), ...many(69, 29)] : many(100, 30))))
      renderPage('followers')
      await screen.findByRole('link', { name: 'u100' })
      await userEvent.click(screen.getByRole('button', { name: 'Daha fazla göster' }))

      await screen.findByRole('link', { name: 'u41' })
      expect(screen.getAllByRole('link', { name: 'u71' })).toHaveLength(1)
      expect(screen.getAllByRole('listitem')).toHaveLength(59)
    })

    it('keeps the list and offers a retry when loading more fails', async () => {
      let fail = true
      mockApi(followers((q) => (q.has('before') ? (fail ? json(500, { error: 'boom' }) : json(200, many(70, 1))) : json(200, many(100, 30)))))
      renderPage('followers')
      await screen.findByRole('link', { name: 'u100' })
      await userEvent.click(screen.getByRole('button', { name: 'Daha fazla göster' }))
      expect(await screen.findByText('Daha fazlası yüklenemedi.')).toBeInTheDocument()
      expect(screen.getAllByRole('listitem')).toHaveLength(30)

      fail = false
      await userEvent.click(screen.getByRole('button', { name: 'Tekrar dene' }))
      expect(await screen.findByRole('link', { name: 'u70' })).toBeInTheDocument()
    })

    it('ignores a second click while the next page is on its way', async () => {
      let release: () => void = () => {}
      const api = mockApi(followers((q) => (q.has('before')
        ? new Promise<Response>((resolve) => { release = () => resolve(json(200, many(70, 30))) })
        : json(200, many(100, 30)))))
      renderPage('followers')
      await screen.findByRole('link', { name: 'u100' })
      await userEvent.click(screen.getByRole('button', { name: 'Daha fazla göster' }))
      expect(await screen.findByRole('button', { name: 'Yükleniyor…' })).toBeDisabled()
      release()
      await vi.waitFor(() => expect(screen.getAllByRole('listitem')).toHaveLength(60))
      expect(api.to('GET /api/users/2/followers').filter((call) => queryOf(call).has('before'))).toHaveLength(1)
    })
  })

  it('explains that the lists of a private account need a follow, and offers no search', async () => {
    mockApi(followers(() => json(403, { error: "this account's follow lists are private" })))
    renderPage('followers')

    expect(await screen.findByText('Bu hesabın listelerini görmek için onu takip etmelisin.')).toBeInTheDocument()
    expect(screen.queryByLabelText('Listede ara')).not.toBeInTheDocument()
    expect(await screen.findByRole('link', { name: /← bob/ })).toBeInTheDocument()
  })

  it('treats an unknown user as not found', async () => {
    mockApi({
      'GET /api/users/2': () => json(404, { error: 'user not found: 2' }),
      'GET /api/users/2/followers': () => json(404, { error: 'user not found: 2' }),
    })
    renderPage('followers')
    expect(await screen.findByText('Kullanıcı bulunamadı.')).toBeInTheDocument()
  })

  it('treats a missing list as not found even if the profile loaded', async () => {
    mockApi(followers(() => json(404, { error: 'user not found: 2' })))
    renderPage('followers')
    expect(await screen.findByText('Kullanıcı bulunamadı.')).toBeInTheDocument()
  })

  it('treats a nonsense id as not found without calling the API', async () => {
    const api = mockApi({})
    renderPage('followers', '/profil/abc/takipciler')
    expect(await screen.findByText('Kullanıcı bulunamadı.')).toBeInTheDocument()
    expect(api.calls).toHaveLength(0)
  })

  it('shows an error with a retry when loading fails', async () => {
    let fail = true
    mockApi(followers(() => (fail ? json(500, { error: 'boom' }) : json(200, people))))
    renderPage('followers')
    expect(await screen.findByText('Liste yüklenemedi.')).toBeInTheDocument()

    fail = false
    await userEvent.click(screen.getByRole('button', { name: 'Tekrar dene' }))
    expect(await screen.findByRole('link', { name: 'zeynep' })).toBeInTheDocument()
  })

  it('starts each list afresh when you move from one to the other', async () => {
    mockApi({
      ...owner(),
      'GET /api/users/2/followers': () => json(200, people),
      'GET /api/users/2/following': () => json(200, [entry(3, 'can')]),
    })
    render(
      <MemoryRouter initialEntries={['/profil/2/takipciler']}>
        <Link to="/profil/2/takip-edilenler">go to following</Link>
        <Routes>
          <Route path="/profil/:id/takipciler" element={<FollowListPage kind="followers" />} />
          <Route path="/profil/:id/takip-edilenler" element={<FollowListPage kind="following" />} />
        </Routes>
      </MemoryRouter>,
    )
    await screen.findByRole('link', { name: 'zeynep' })
    await userEvent.type(screen.getByLabelText('Listede ara'), 'zey')

    await userEvent.click(screen.getByRole('link', { name: 'go to following' }))
    expect(await screen.findByRole('link', { name: 'can' })).toBeInTheDocument()
    expect(screen.getByLabelText('Listede ara')).toHaveValue('')
    expect(screen.queryByRole('link', { name: 'zeynep' })).not.toBeInTheDocument()
  })
})
