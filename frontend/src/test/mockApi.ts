import { vi } from 'vitest'

type Handler = (request: Request) => Response | Promise<Response>

export const json = (status: number, body?: unknown): Response =>
  new Response(body === undefined ? null : JSON.stringify(body), {
    status,
    headers: body === undefined ? undefined : { 'Content-Type': 'application/json' },
  })

export const user = {
  id: 1,
  username: 'alice',
  email: 'alice@example.com',
  privateAccount: false,
  role: 'USER' as 'USER' | 'ADMIN',
  createdAt: '2026-01-01T00:00:00Z',
}

export const adminUser = { ...user, role: 'ADMIN' as const }

export const postFixture = (overrides: Record<string, unknown> = {}) => ({
  id: 1,
  userId: 2,
  authorUsername: 'bob',
  caption: 'a day at the lake',
  status: 'PUBLISHED',
  likeCount: 3,
  likedByMe: false,
  commentCount: 2,
  imageUrl: 'http://localhost:3900/instaklon-media/posts/1.png?X-Amz-Signature=abc',
  createdAt: '2026-01-01T00:00:00Z',
  ...overrides,
})

export const profileFixture = (overrides: Record<string, unknown> = {}) => ({
  id: 2,
  username: 'bob',
  privateAccount: false,
  createdAt: '2026-01-01T00:00:00Z',
  postCount: 2,
  followerCount: 5,
  followingCount: 3,
  relationship: 'NONE',
  canViewPosts: true,
  ...overrides,
})

export const notificationFixture = (overrides: Record<string, unknown> = {}) => ({
  id: 1,
  type: 'LIKE',
  actorUserId: 2,
  actorUsername: 'bob',
  postId: 9,
  read: false,
  createdAt: '2026-01-01T00:00:00Z',
  ...overrides,
})

export const followRequestFixture = (overrides: Record<string, unknown> = {}) => ({
  id: 5,
  followerId: 3,
  followerUsername: 'carol',
  createdAt: '2026-01-01T00:00:00Z',
  ...overrides,
})

export const authBody = (accessToken: string) => ({ accessToken, userId: 1, username: 'alice' })

export type Call = { key: string; request: Request }

// Replaces global fetch with a router keyed by "METHOD /path". An unmocked
// request fails the test loudly instead of silently reaching the network.
export function mockApi(routes: Record<string, Handler>) {
  const calls: Call[] = []
  const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const request = input instanceof Request ? input : new Request(input, init)
    const key = `${request.method} ${new URL(request.url).pathname}`
    calls.push({ key, request })
    const handler = routes[key]
    if (!handler) throw new Error(`unmocked request: ${key}`)
    return handler(request)
  })
  vi.stubGlobal('fetch', fetchMock)
  return {
    calls,
    count: (key: string) => calls.filter((call) => call.key === key).length,
    to: (key: string) => calls.filter((call) => call.key === key),
  }
}
