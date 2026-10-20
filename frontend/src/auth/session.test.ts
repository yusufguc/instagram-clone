import { afterEach, describe, expect, it, vi } from 'vitest'
import { authBody, json, mockApi } from '../test/mockApi'
import { getAccessToken, refreshAccessToken, setAccessToken } from './session'

afterEach(() => {
  setAccessToken(null)
  vi.unstubAllGlobals()
})

describe('refreshAccessToken', () => {
  it('shares one request between concurrent callers', async () => {
    const api = mockApi({
      'POST /api/auth/refresh': async () => {
        await new Promise((resolve) => setTimeout(resolve, 10))
        return json(200, authBody('t1'))
      },
    })

    const [a, b] = await Promise.all([refreshAccessToken(), refreshAccessToken()])

    expect(a).toEqual({ kind: 'ok', accessToken: 't1' })
    expect(b).toEqual(a)
    expect(api.count('POST /api/auth/refresh')).toBe(1)
    expect(getAccessToken()).toBe('t1')
  })

  it('starts a fresh request once the previous one has finished', async () => {
    const api = mockApi({ 'POST /api/auth/refresh': () => json(200, authBody('t1')) })

    await refreshAccessToken()
    await refreshAccessToken()

    expect(api.count('POST /api/auth/refresh')).toBe(2)
  })

  it('sends the cookie (credentials included) and no body', async () => {
    const api = mockApi({ 'POST /api/auth/refresh': () => json(200, authBody('t1')) })

    await refreshAccessToken()

    const request = api.calls[0].request
    expect(request.credentials).toBe('include')
    expect(await request.text()).toBe('')
  })

  it('reports a rejected session and forgets the old token', async () => {
    setAccessToken('old')
    mockApi({ 'POST /api/auth/refresh': () => json(401, { error: 'invalid credentials' }) })

    expect(await refreshAccessToken()).toEqual({ kind: 'rejected' })
    expect(getAccessToken()).toBeNull()
  })

  it('does not treat a network failure as a logout', async () => {
    setAccessToken('still-here')
    mockApi({
      'POST /api/auth/refresh': () => {
        throw new TypeError('Failed to fetch')
      },
    })

    expect(await refreshAccessToken()).toEqual({ kind: 'unreachable' })
    expect(getAccessToken()).toBe('still-here')
  })

  it.each([500, 502, 503, 504, 429, 408])('does not treat a %i as the end of the session', async (status) => {
    setAccessToken('still-here')
    mockApi({ 'POST /api/auth/refresh': () => json(status, { error: 'try later' }) })

    expect(await refreshAccessToken()).toEqual({ kind: 'unreachable' })
    expect(getAccessToken()).toBe('still-here')
  })

  it('does not treat an unreadable answer as the end of the session either', async () => {
    setAccessToken('still-here')
    mockApi({ 'POST /api/auth/refresh': () => new Response('<html>bad gateway</html>', { status: 200 }) })

    expect(await refreshAccessToken()).toEqual({ kind: 'unreachable' })
    expect(getAccessToken()).toBe('still-here')
  })

  it('waits for the cross-tab lock before calling the server', async () => {
    const api = mockApi({ 'POST /api/auth/refresh': () => json(200, authBody('t1')) })
    const requested: string[] = []
    let grant: () => void = () => {}
    vi.stubGlobal('navigator', {
      locks: {
        request: (name: string, task: () => Promise<unknown>) =>
          new Promise((resolve) => {
            requested.push(name)
            grant = () => resolve(task())
          }),
      },
    })

    const pending = refreshAccessToken()
    await Promise.resolve()

    expect(requested).toEqual(['instaklon-refresh'])
    expect(api.count('POST /api/auth/refresh')).toBe(0)

    grant()
    expect(await pending).toEqual({ kind: 'ok', accessToken: 't1' })
    expect(api.count('POST /api/auth/refresh')).toBe(1)
  })

  it('releases the lock path for the next refresh even after a failure', async () => {
    let locked = 0
    vi.stubGlobal('navigator', {
      locks: { request: (_name: string, task: () => Promise<unknown>) => (locked++, task()) },
    })
    const responses = [() => json(401), () => json(200, authBody('t2'))]
    mockApi({ 'POST /api/auth/refresh': () => responses.shift()!() })

    expect(await refreshAccessToken()).toEqual({ kind: 'rejected' })
    expect(await refreshAccessToken()).toEqual({ kind: 'ok', accessToken: 't2' })
    expect(locked).toBe(2)
  })
})
