import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { json, mockApi, profileFixture } from '../test/mockApi'
import FollowListPage from './FollowListPage'

afterEach(() => vi.unstubAllGlobals())

const person = (id: number, username: string, privateAccount = false) => ({
  id, username, privateAccount, createdAt: '2026-01-01T00:00:00Z',
})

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

const people = [person(5, 'Ayşe'), person(6, 'mehmet', true), person(7, 'zeynep')]

describe('FollowListPage', () => {
  it('lists followers, each linking to a profile, marking private accounts', async () => {
    mockApi({
      'GET /api/users/2': () => json(200, profileFixture()),
      'GET /api/users/2/followers': () => json(200, people),
    })
    renderPage('followers')

    expect(await screen.findByRole('heading', { name: 'Takipçiler' })).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Ayşe' })).toHaveAttribute('href', '/profil/5')
    expect(screen.getByRole('link', { name: /mehmet/ })).toHaveAttribute('href', '/profil/6')
    expect(screen.getByRole('link', { name: /mehmet/ })).toHaveTextContent('Gizli hesap')
    expect(screen.getByRole('link', { name: 'zeynep' })).toBeInTheDocument()
    expect(screen.getByRole('link', { name: /← bob/ })).toHaveAttribute('href', '/profil/2')
  })

  it('asks the following endpoint for the following list', async () => {
    const api = mockApi({
      'GET /api/users/2': () => json(200, profileFixture()),
      'GET /api/users/2/following': () => json(200, [person(8, 'can')]),
    })
    renderPage('following')

    expect(await screen.findByRole('heading', { name: 'Takip edilenler' })).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'can' })).toBeInTheDocument()
    expect(api.count('GET /api/users/2/following')).toBe(1)
    expect(api.count('GET /api/users/2/followers')).toBe(0)
  })

  it('filters the list as you type, ignoring case and Turkish letters', async () => {
    mockApi({
      'GET /api/users/2': () => json(200, profileFixture()),
      'GET /api/users/2/followers': () => json(200, people),
    })
    renderPage('followers')
    await screen.findByRole('link', { name: 'zeynep' })

    await userEvent.type(screen.getByLabelText('Listede ara'), 'AYŞ')
    expect(screen.getByRole('link', { name: 'Ayşe' })).toBeInTheDocument()
    expect(screen.queryByRole('link', { name: 'zeynep' })).not.toBeInTheDocument()

    await userEvent.clear(screen.getByLabelText('Listede ara'))
    await userEvent.type(screen.getByLabelText('Listede ara'), 'yokboyle')
    expect(screen.getByText('Eşleşen kullanıcı yok.')).toBeInTheDocument()
  })

  it('matches Turkish dotless i: "I" finds "ı"', async () => {
    mockApi({
      'GET /api/users/2': () => json(200, profileFixture()),
      'GET /api/users/2/followers': () => json(200, [person(5, 'ışık'), person(6, 'iris')]),
    })
    renderPage('followers')
    await screen.findByRole('link', { name: 'iris' })

    await userEvent.type(screen.getByLabelText('Listede ara'), 'IŞ')
    expect(screen.getByRole('link', { name: 'ışık' })).toBeInTheDocument()
    expect(screen.queryByRole('link', { name: 'iris' })).not.toBeInTheDocument()
  })

  it('treats a missing list as not found even if the profile loaded', async () => {
    mockApi({
      'GET /api/users/2': () => json(200, profileFixture()),
      'GET /api/users/2/followers': () => json(404, { error: 'user not found: 2' }),
    })
    renderPage('followers')
    expect(await screen.findByText('Kullanıcı bulunamadı.')).toBeInTheDocument()
  })

  it.each([
    ['followers', 'Henüz takipçi yok.'],
    ['following', 'Henüz kimseyi takip etmiyor.'],
  ] as const)('says when the %s list is empty', async (kind, text) => {
    mockApi({
      'GET /api/users/2': () => json(200, profileFixture()),
      'GET /api/users/2/followers': () => json(200, []),
      'GET /api/users/2/following': () => json(200, []),
    })
    renderPage(kind)
    expect(await screen.findByText(text)).toBeInTheDocument()
    expect(screen.queryByLabelText('Listede ara')).not.toBeInTheDocument()
  })

  it('explains that the lists of a private account need a follow', async () => {
    mockApi({
      'GET /api/users/2': () => json(200, profileFixture({ privateAccount: true })),
      'GET /api/users/2/followers': () => json(403, { error: "this account's follow lists are private" }),
    })
    renderPage('followers')

    expect(await screen.findByText('Bu hesabın listelerini görmek için onu takip etmelisin.')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: /← bob/ })).toBeInTheDocument()
    expect(screen.queryByLabelText('Listede ara')).not.toBeInTheDocument()
  })

  it('treats an unknown user as not found', async () => {
    mockApi({
      'GET /api/users/2': () => json(404, { error: 'user not found: 2' }),
      'GET /api/users/2/followers': () => json(404, { error: 'user not found: 2' }),
    })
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
    mockApi({
      'GET /api/users/2': () => json(200, profileFixture()),
      'GET /api/users/2/followers': () => (fail ? json(500, { error: 'boom' }) : json(200, people)),
    })
    renderPage('followers')
    expect(await screen.findByText('Liste yüklenemedi.')).toBeInTheDocument()

    fail = false
    await userEvent.click(screen.getByRole('button', { name: 'Tekrar dene' }))
    expect(await screen.findByRole('link', { name: 'zeynep' })).toBeInTheDocument()
  })
})
