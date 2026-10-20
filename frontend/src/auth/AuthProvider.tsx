import { useCallback, useEffect, useMemo, useState, type ReactNode } from 'react'
import { api } from '../api/client'
import { toApiError } from '../api/errors'
import { AuthContext, type AuthContextValue, type AuthState, type CurrentUser } from './auth-context'
import { onSessionExpired, refreshAccessToken, setAccessToken } from './session'

type UserResult = { kind: 'ok'; user: CurrentUser } | { kind: 'refused' } | { kind: 'unavailable' }

async function loadCurrentUser(): Promise<UserResult> {
  try {
    const { data, response } = await api.GET('/api/users/me')
    if (data) return { kind: 'ok', user: data }
    return response.status === 401 ? { kind: 'refused' } : { kind: 'unavailable' }
  } catch {
    return { kind: 'unavailable' }
  }
}

// Whether there is a session to pick up when the app starts. The three answers are different things for the
// user: signed in, certainly not signed in, and "cannot tell because the server is not answering".
async function restoreSession(): Promise<AuthState> {
  const refreshed = await refreshAccessToken()
  if (refreshed.kind === 'rejected') return { status: 'anonymous' }
  if (refreshed.kind === 'unreachable') return { status: 'unavailable' }
  const result = await loadCurrentUser()
  if (result.kind === 'ok') return { status: 'authenticated', user: result.user }
  return result.kind === 'refused' ? { status: 'anonymous' } : { status: 'unavailable' }
}

export function AuthProvider({ children }: { children: ReactNode }) {
  const [state, setState] = useState<AuthState>({ status: 'loading' })
  const [attempt, setAttempt] = useState(0)

  // On load the access token is gone (it lives in memory), but the refresh
  // cookie may still be valid: trade it for a new token to restore the session.
  useEffect(() => {
    let cancelled = false
    void (async () => {
      const restored = await restoreSession()
      if (!cancelled) setState(restored)
    })()
    return () => {
      cancelled = true
    }
  }, [attempt])

  const retry = useCallback(() => {
    setState({ status: 'loading' })
    setAttempt((current) => current + 1)
  }, [])

  // Only a session that was live can expire; the flag lets the sign-in page say why the user is back there.
  useEffect(
    () => onSessionExpired(() => setState((current) => (current.status === 'authenticated' ? { status: 'anonymous', sessionExpired: true } : current))),
    [],
  )

  const signIn = useCallback(async (accessToken: string) => {
    setAccessToken(accessToken)
    const result = await loadCurrentUser()
    if (result.kind !== 'ok') {
      setAccessToken(null)
      throw toApiError(500, null)
    }
    setState({ status: 'authenticated', user: result.user })
  }, [])

  const value = useMemo<AuthContextValue>(
    () => ({
      state,
      async login(email, password) {
        const { data, error, response } = await api.POST('/api/auth/login', { body: { email, password } })
        if (!data) throw toApiError(response.status, error)
        await signIn(data.accessToken)
      },
      async register(username, email, password) {
        const { data, error, response } = await api.POST('/api/auth/register', {
          body: { username, email, password },
        })
        if (!data) throw toApiError(response.status, error)
        await signIn(data.accessToken)
      },
      // Only the server can clear the httpOnly refresh cookie. If the request
      // fails we stay signed in (and say so) instead of looking logged out
      // while a reload would quietly restore the session.
      async logout() {
        const { response } = await api.POST('/api/auth/logout')
        if (!response.ok) throw toApiError(response.status, null)
        setAccessToken(null)
        setState({ status: 'anonymous' })
      },
      retry,
    }),
    [state, signIn, retry],
  )

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>
}
