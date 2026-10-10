import createClient, { type Middleware } from 'openapi-fetch'
import { API_BASE_URL } from '../config'
import { getAccessToken, notifySessionExpired, refreshAccessToken } from '../auth/session'
import type { paths } from './schema'

// Copies of in-flight requests, kept so a request that comes back 401 can be
// replayed with a fresh token (a Request's body can only be read once).
const replayable = new Map<string, Request>()

const isAuthEndpoint = (schemaPath: string) => schemaPath.startsWith('/api/auth/')

const authMiddleware: Middleware = {
  onRequest({ request, id, schemaPath }) {
    // The UI is Turkish; asking for Turkish makes the API's validation messages
    // match it whatever language the browser is set to.
    request.headers.set('Accept-Language', 'tr')
    if (isAuthEndpoint(schemaPath)) {
      return request
    }
    const token = getAccessToken()
    if (token) {
      request.headers.set('Authorization', `Bearer ${token}`)
    }
    replayable.set(id, request.clone())
    return request
  },

  async onResponse({ response, id, options }) {
    const original = replayable.get(id)
    replayable.delete(id)
    if (response.status !== 401 || !original) {
      return response
    }

    const refreshed = await refreshAccessToken()
    if (refreshed.kind === 'unreachable') {
      return response
    }
    if (refreshed.kind === 'rejected') {
      notifySessionExpired()
      return response
    }

    // One replay only, straight through options.fetch so it can't loop back
    // into this middleware.
    original.headers.set('Authorization', `Bearer ${refreshed.accessToken}`)
    const replayed = await options.fetch(original)
    if (replayed.status === 401) {
      notifySessionExpired()
    }
    return replayed
  },

  onError({ id }) {
    replayable.delete(id)
  },
}

export const api = createClient<paths>({
  baseUrl: API_BASE_URL,
  credentials: 'include',
  // Looked up per call, not captured at import, so tests can stub fetch.
  fetch: (request) => globalThis.fetch(request),
})

api.use(authMiddleware)
