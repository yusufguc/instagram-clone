import { act, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { json, mockApi } from '../test/mockApi'
import SearchPage from './SearchPage'

beforeEach(() => vi.useFakeTimers({ shouldAdvanceTime: true }))
afterEach(() => {
  vi.useRealTimers()
  vi.unstubAllGlobals()
})

const person = (id: number, username: string, privateAccount = false) => ({
  id, username, privateAccount, createdAt: '2026-01-01T00:00:00Z',
})

const renderPage = () => render(<MemoryRouter><SearchPage /></MemoryRouter>)
const settle = () => act(() => vi.advanceTimersByTimeAsync(300))
const queryOf = (call: { request: Request }) => new URL(call.request.url).searchParams.get('q')

describe('SearchPage', () => {
  it('asks for a name before anything is typed, without calling the API', () => {
    const api = mockApi({})
    renderPage()
    expect(screen.getByText('Aramak istediğin kullanıcının adını yaz.')).toBeInTheDocument()
    expect(api.calls).toHaveLength(0)
  })

  it('waits for a pause in typing, then searches once with the whole text', async () => {
    const api = mockApi({ 'GET /api/users/search': () => json(200, [person(5, 'ayse')]) })
    renderPage()
    await userEvent.type(screen.getByLabelText('Kullanıcı ara'), 'ays')

    expect(api.count('GET /api/users/search')).toBe(0)
    expect(screen.getByText('Aranıyor…')).toBeInTheDocument()
    await settle()

    expect(api.count('GET /api/users/search')).toBe(1)
    expect(queryOf(api.to('GET /api/users/search')[0])).toBe('ays')
    expect(await screen.findByRole('link', { name: 'ayse' })).toHaveAttribute('href', '/profil/5')
  })

  it('marks private accounts in the results', async () => {
    mockApi({ 'GET /api/users/search': () => json(200, [person(6, 'mehmet', true)]) })
    renderPage()
    await userEvent.type(screen.getByLabelText('Kullanıcı ara'), 'meh')
    await settle()
    expect(await screen.findByRole('link', { name: /mehmet/ })).toHaveTextContent('Gizli hesap')
  })

  it('trims the text and never searches for blanks', async () => {
    const api = mockApi({ 'GET /api/users/search': () => json(200, []) })
    renderPage()
    await userEvent.type(screen.getByLabelText('Kullanıcı ara'), '   ')
    await settle()
    expect(api.calls).toHaveLength(0)
    expect(screen.getByText('Aramak istediğin kullanıcının adını yaz.')).toBeInTheDocument()

    await userEvent.type(screen.getByLabelText('Kullanıcı ara'), ' can ')
    await settle()
    expect(queryOf(api.to('GET /api/users/search')[0])).toBe('can')
  })

  it('says when nobody matches', async () => {
    mockApi({ 'GET /api/users/search': () => json(200, []) })
    renderPage()
    await userEvent.type(screen.getByLabelText('Kullanıcı ara'), 'zzz')
    await settle()
    expect(await screen.findByText('Kullanıcı bulunamadı.')).toBeInTheDocument()
  })

  it('says so when the search fails, and recovers on the next one', async () => {
    let fail = true
    mockApi({ 'GET /api/users/search': () => (fail ? json(500, { error: 'boom' }) : json(200, [person(5, 'ayse')])) })
    renderPage()
    await userEvent.type(screen.getByLabelText('Kullanıcı ara'), 'ay')
    await settle()
    expect(await screen.findByRole('alert')).toHaveTextContent('Arama yapılamadı')

    fail = false
    await userEvent.type(screen.getByLabelText('Kullanıcı ara'), 's')
    await settle()
    expect(await screen.findByRole('link', { name: 'ayse' })).toBeInTheDocument()
  })

  it('never shows the answer of an older search over a newer one', async () => {
    const slow: Array<() => void> = []
    mockApi({
      'GET /api/users/search': (request) => {
        const q = new URL(request.url).searchParams.get('q')
        if (q === 'ay') return new Promise<Response>((resolve) => slow.push(() => resolve(json(200, [person(1, 'old-result')]))))
        return Promise.resolve(json(200, [person(2, 'new-result')]))
      },
    })
    renderPage()
    const box = screen.getByLabelText('Kullanıcı ara')
    await userEvent.type(box, 'ay')
    await settle() // "ay" is now in flight
    await userEvent.type(box, 's')
    await settle()
    expect(await screen.findByRole('link', { name: 'new-result' })).toBeInTheDocument()

    await act(async () => slow.forEach((release) => release())) // the old answer arrives late
    expect(screen.queryByRole('link', { name: 'old-result' })).not.toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'new-result' })).toBeInTheDocument()
  })

  it('does not leave the old results up while a changed search is pending', async () => {
    mockApi({ 'GET /api/users/search': () => json(200, [person(5, 'ayse')]) })
    renderPage()
    await userEvent.type(screen.getByLabelText('Kullanıcı ara'), 'ay')
    await settle()
    await screen.findByRole('link', { name: 'ayse' })

    await userEvent.type(screen.getByLabelText('Kullanıcı ara'), 's')
    expect(screen.queryByRole('link', { name: 'ayse' })).not.toBeInTheDocument()
    expect(screen.getByText('Aranıyor…')).toBeInTheDocument()
  })

  it('goes back to the hint when the box is cleared', async () => {
    mockApi({ 'GET /api/users/search': () => json(200, [person(5, 'ayse')]) })
    renderPage()
    await userEvent.type(screen.getByLabelText('Kullanıcı ara'), 'ay')
    await settle()
    await screen.findByRole('link', { name: 'ayse' })

    await userEvent.clear(screen.getByLabelText('Kullanıcı ara'))
    expect(screen.queryByRole('link', { name: 'ayse' })).not.toBeInTheDocument()
    expect(screen.getByText('Aramak istediğin kullanıcının adını yaz.')).toBeInTheDocument()
  })
})
