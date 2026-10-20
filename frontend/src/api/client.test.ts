import { afterEach, describe, expect, it, vi } from 'vitest'
import { onSessionExpired, setAccessToken } from '../auth/session'
import { authBody, json, mockApi, user } from '../test/mockApi'
import { api } from './client'

afterEach(() => {
  setAccessToken(null)
  vi.unstubAllGlobals()
})

const bearer = (request: Request) => request.headers.get('Authorization')

describe('api client', () => {
  it('sends the access token on normal requests but not on auth endpoints', async () => {
    setAccessToken('tok')
    const mock = mockApi({
      'GET /api/users/me': () => json(200, user),
      'POST /api/auth/login': () => json(200, authBody('x')),
    })

    await api.GET('/api/users/me')
    await api.POST('/api/auth/login', { body: { email: 'a@b.co', password: 'password123' } })

    expect(bearer(mock.to('GET /api/users/me')[0].request)).toBe('Bearer tok')
    expect(bearer(mock.to('POST /api/auth/login')[0].request)).toBeNull()
  })

  it('on a 401 refreshes once and replays the request with the new token', async () => {
    setAccessToken('stale')
    const mock = mockApi({
      'GET /api/users/me': (request) => (bearer(request) === 'Bearer fresh' ? json(200, user) : json(401)),
      'POST /api/auth/refresh': () => json(200, authBody('fresh')),
    })

    const { data, response } = await api.GET('/api/users/me')

    expect(response.status).toBe(200)
    expect(data?.username).toBe('alice')
    expect(mock.to('GET /api/users/me').map((c) => bearer(c.request))).toEqual(['Bearer stale', 'Bearer fresh'])
    expect(mock.count('POST /api/auth/refresh')).toBe(1)
  })

  it('replays a request body intact', async () => {
    setAccessToken('stale')
    const mock = mockApi({
      'PATCH /api/users/me/privacy': (request) =>
        bearer(request) === 'Bearer fresh' ? json(200, { ...user, privateAccount: true }) : json(401),
      'POST /api/auth/refresh': () => json(200, authBody('fresh')),
    })

    const { data } = await api.PATCH('/api/users/me/privacy', { body: { privateAccount: true } })

    expect(data?.privateAccount).toBe(true)
    const [first, second] = mock.to('PATCH /api/users/me/privacy')
    expect(await first.request.json()).toEqual({ privateAccount: true })
    expect(await second.request.json()).toEqual({ privateAccount: true })
  })

  it('shares one refresh between several simultaneous 401s', async () => {
    setAccessToken('stale')
    const mock = mockApi({
      'GET /api/users/me': (request) => (bearer(request) === 'Bearer fresh' ? json(200, user) : json(401)),
      'POST /api/auth/refresh': async () => {
        await new Promise((resolve) => setTimeout(resolve, 10))
        return json(200, authBody('fresh'))
      },
    })

    const results = await Promise.all([api.GET('/api/users/me'), api.GET('/api/users/me'), api.GET('/api/users/me')])

    expect(results.map((r) => r.response.status)).toEqual([200, 200, 200])
    expect(mock.count('POST /api/auth/refresh')).toBe(1)
  })

  it('ends the session when the refresh is rejected', async () => {
    setAccessToken('stale')
    const expired = vi.fn()
    const unsubscribe = onSessionExpired(expired)
    mockApi({
      'GET /api/users/me': () => json(401),
      'POST /api/auth/refresh': () => json(401, { error: 'invalid credentials' }),
    })

    const { response } = await api.GET('/api/users/me')
    unsubscribe()

    expect(response.status).toBe(401)
    expect(expired).toHaveBeenCalledTimes(1)
  })

  it('gives up after one replay instead of looping', async () => {
    setAccessToken('stale')
    const expired = vi.fn()
    const unsubscribe = onSessionExpired(expired)
    const mock = mockApi({
      'GET /api/users/me': () => json(401),
      'POST /api/auth/refresh': () => json(200, authBody('fresh')),
    })

    const { response } = await api.GET('/api/users/me')
    unsubscribe()

    expect(response.status).toBe(401)
    expect(mock.count('GET /api/users/me')).toBe(2)
    expect(mock.count('POST /api/auth/refresh')).toBe(1)
    expect(expired).toHaveBeenCalledTimes(1)
  })

  it('keeps the session when the refresh cannot be reached', async () => {
    setAccessToken('stale')
    const expired = vi.fn()
    const unsubscribe = onSessionExpired(expired)
    mockApi({
      'GET /api/users/me': () => json(401),
      'POST /api/auth/refresh': () => {
        throw new TypeError('Failed to fetch')
      },
    })

    const { response } = await api.GET('/api/users/me')
    unsubscribe()

    expect(response.status).toBe(401)
    expect(expired).not.toHaveBeenCalled()
  })

  it.each([500, 502, 503])('keeps the session when the refresh answers %i (the server is struggling, not saying no)', async (status) => {
    setAccessToken('stale')
    const expired = vi.fn()
    const unsubscribe = onSessionExpired(expired)
    mockApi({
      'GET /api/users/me': () => json(401),
      'POST /api/auth/refresh': () => json(status, { error: 'try later' }),
    })

    const { response } = await api.GET('/api/users/me')
    unsubscribe()

    expect(response.status).toBe(401)
    expect(expired).not.toHaveBeenCalled()
  })

  it('asks the API for Turkish messages on every request, auth endpoints included', async () => {
    setAccessToken('tok')
    const mock = mockApi({
      'GET /api/users/me': () => json(200, user),
      'POST /api/auth/login': () => json(200, authBody('x')),
    })

    await api.GET('/api/users/me')
    await api.POST('/api/auth/login', { body: { email: 'a@b.co', password: 'password123' } })

    expect(mock.to('GET /api/users/me')[0].request.headers.get('Accept-Language')).toBe('tr')
    expect(mock.to('POST /api/auth/login')[0].request.headers.get('Accept-Language')).toBe('tr')
  })

  it('keeps the Turkish Accept-Language on a replayed request', async () => {
    setAccessToken('stale')
    const mock = mockApi({
      'GET /api/users/me': (request) => (bearer(request) === 'Bearer fresh' ? json(200, user) : json(401)),
      'POST /api/auth/refresh': () => json(200, authBody('fresh')),
    })

    await api.GET('/api/users/me')

    const [, replayed] = mock.to('GET /api/users/me')
    expect(replayed.request.headers.get('Accept-Language')).toBe('tr')
  })
})
