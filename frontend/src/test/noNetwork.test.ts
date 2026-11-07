import { describe, expect, it, vi } from 'vitest'
import { mockApi, json } from './mockApi'

// The tests' default API address is localhost:8080, which on a developer's machine is often the real backend. A request
// that slips out between two tests (one still in flight when its test ends) would reach it, be answered with a real
// 401, and make the app start a refresh that lands on the next test's stub: the flaky "refreshes only once" failure.
describe('the test environment', () => {
  it('has no way to reach a real server, even when one is listening', async () => {
    await expect(fetch('http://localhost:8080/api/feed')).rejects.toThrow(/network/i)
  })

  it('goes back to that after a test has used mockApi', async () => {
    mockApi({ 'GET /api/a': () => json(200) })
    expect((await fetch('http://x/api/a')).status).toBe(200)

    vi.unstubAllGlobals()

    await expect(fetch('http://localhost:8080/api/feed')).rejects.toThrow(/network/i)
  })
})
