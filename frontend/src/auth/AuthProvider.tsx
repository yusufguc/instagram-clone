import { useCallback, useEffect, useMemo, useState, type ReactNode } from 'react'
import { api } from '../api/client'
import { toApiError } from '../api/errors'
import { AuthContext, type AuthContextValue, type AuthState, type CurrentUser } from './auth-context'
import { onSessionExpired, refreshAccessToken, setAccessToken } from './session'

async function fetchCurrentUser(): Promise<CurrentUser | null> {
  const { data } = await api.GET('/api/users/me')
  return data ?? null
}

export function AuthProvider({ children }: { children: ReactNode }) {
  const [state, setState] = useState<AuthState>({ status: 'loading' })

  // On load the access token is gone (it lives in memory), but the refresh
  // cookie may still be valid: trade it for a new token to restore the session.
  useEffect(() => {
    let cancelled = false
    void (async () => {
      const refreshed = await refreshAccessToken()
      const user = refreshed.kind === 'ok' ? await fetchCurrentUser() : null
      if (!cancelled) {
        setState(user ? { status: 'authenticated', user } : { status: 'anonymous' })
      }
    })()
    return () => {
      cancelled = true
    }
  }, [])

  // Only a session that was live can expire; the flag lets the sign-in page say why the user is back there.
  useEffect(
    () => onSessionExpired(() => setState((current) => (current.status === 'authenticated' ? { status: 'anonymous', sessionExpired: true } : current))),
    [],
  )

  const signIn = useCallback(async (accessToken: string) => {
    setAccessToken(accessToken)
    const user = await fetchCurrentUser()
    if (!user) {
      setAccessToken(null)
      throw toApiError(500, null)
    }
    setState({ status: 'authenticated', user })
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
    }),
    [state, signIn],
  )

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>
}
