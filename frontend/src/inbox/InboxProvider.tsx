import { useCallback, useEffect, useMemo, useState, type ReactNode } from 'react'
import { useLocation } from 'react-router'
import { api } from '../api/client'
import { useAuth } from '../auth/useAuth'
import { InboxContext } from './inbox-context'

const POLL_INTERVAL_MS = 60_000

// Keeps the count on the header's bell fresh: on every page change, when the tab
// regains focus, once a minute, and whenever a page asks (after it changed something).
export function InboxProvider({ children }: { children: ReactNode }) {
  const { state } = useAuth()
  const authenticated = state.status === 'authenticated'
  const { pathname } = useLocation()
  const [total, setTotal] = useState(0)

  const refresh = useCallback(() => {
    void (async () => {
      try {
        const [unread, requests] = await Promise.all([
          api.GET('/api/notifications/unread-count'),
          api.GET('/api/follow-requests/count'),
        ])
        if (unread.data && requests.data) setTotal(unread.data.count + requests.data.count)
      } catch {
        // a missed refresh just leaves the previous number up
      }
    })()
  }, [])

  useEffect(() => {
    if (!authenticated) return
    refresh()
  }, [authenticated, pathname, refresh])

  useEffect(() => {
    if (!authenticated) return
    const timer = setInterval(refresh, POLL_INTERVAL_MS)
    window.addEventListener('focus', refresh)
    return () => {
      clearInterval(timer)
      window.removeEventListener('focus', refresh)
    }
  }, [authenticated, refresh])

  // Nothing carries over from a signed-out session.
  const value = useMemo(() => ({ total: authenticated ? total : 0, refresh }), [authenticated, total, refresh])
  return <InboxContext.Provider value={value}>{children}</InboxContext.Provider>
}
