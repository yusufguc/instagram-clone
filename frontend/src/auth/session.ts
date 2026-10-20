import type { components } from '../api/schema'
import { API_BASE_URL } from '../config'

type AuthResponse = components['schemas']['AuthResponse']

// The access token lives only in memory: gone on reload, unreadable by other
// tabs, and not sitting in storage for an XSS payload to grab. The refresh
// token is an httpOnly cookie the browser sends on its own.
let accessToken: string | null = null

export const getAccessToken = (): string | null => accessToken
export const setAccessToken = (token: string | null): void => {
  accessToken = token
}

export type RefreshResult =
  | { kind: 'ok'; accessToken: string }
  | { kind: 'rejected' } // the server says the session is over (401)
  | { kind: 'unreachable' } // no usable answer (network, 5xx, 429...); we can't tell, so don't log anyone out

let refreshInFlight: Promise<RefreshResult> | null = null

const REFRESH_LOCK = 'instaklon-refresh'

// Tabs share one cookie jar but not memory, so a lock per origin makes their
// refreshes take turns: the second request only goes out after the first has
// rotated the cookie, and so carries the new one instead of the stale one.
// Without Web Locks (very old browsers) only the per-tab sharing below applies.
function exclusively<T>(task: () => Promise<T>): Promise<T> {
  const locks = globalThis.navigator?.locks
  return locks ? locks.request(REFRESH_LOCK, task) : task()
}

// Refresh tokens rotate: each use invalidates the cookie. Two refreshes racing
// with the same cookie would make the second one fail and log the user out, so
// within a tab concurrent callers (several 401s at once, React StrictMode's
// double effect) share one request, and across tabs the lock above orders them.
export function refreshAccessToken(): Promise<RefreshResult> {
  refreshInFlight ??= exclusively(requestRefresh).finally(() => {
    refreshInFlight = null
  })
  return refreshInFlight
}

async function requestRefresh(): Promise<RefreshResult> {
  let response: Response
  try {
    response = await globalThis.fetch(`${API_BASE_URL}/api/auth/refresh`, {
      method: 'POST',
      credentials: 'include',
    })
  } catch {
    return { kind: 'unreachable' }
  }
  // Only a 401 is the server saying the session is over. A 5xx, a throttling 429 or a gateway timeout (the server
  // restarting, a proxy in front of it failing) says nothing about the session, so it must not end it.
  if (response.status === 401) {
    accessToken = null
    return { kind: 'rejected' }
  }
  if (!response.ok) {
    return { kind: 'unreachable' }
  }
  let body: AuthResponse
  try {
    body = (await response.json()) as AuthResponse
  } catch {
    return { kind: 'unreachable' } // a 200 that is not our API's answer (an error page from something in between)
  }
  accessToken = body.accessToken
  return { kind: 'ok', accessToken: body.accessToken }
}

type Listener = () => void
const sessionExpiredListeners = new Set<Listener>()

export function onSessionExpired(listener: Listener): () => void {
  sessionExpiredListeners.add(listener)
  return () => sessionExpiredListeners.delete(listener)
}

export function notifySessionExpired(): void {
  accessToken = null
  sessionExpiredListeners.forEach((listener) => listener())
}
