import { useEffect, useState } from 'react'
import { Search, UserX } from 'lucide-react'
import { api } from '../api/client'
import { EmptyState, ErrorState, LoadingState } from '../components/ui/states'
import { UserList, type UserSummary } from '../components/UserRow'
import { useDocumentTitle } from '../lib/useDocumentTitle'

const DEBOUNCE_MS = 300

type Result = { query: string; users: UserSummary[] } | { query: string; error: true }

export default function SearchPage() {
  useDocumentTitle('Ara')
  const [text, setText] = useState('')
  const [result, setResult] = useState<Result | null>(null)
  const query = text.trim()

  // Wait for a pause in typing, and drop the answer of any search that is no
  // longer the current one.
  useEffect(() => {
    if (!query) return
    let cancelled = false
    const timer = setTimeout(() => {
      void (async () => {
        try {
          const { data } = await api.GET('/api/users/search', { params: { query: { q: query } } })
          if (cancelled) return
          setResult(data ? { query, users: data } : { query, error: true })
        } catch {
          if (!cancelled) setResult({ query, error: true })
        }
      })()
    }, DEBOUNCE_MS)
    return () => {
      cancelled = true
      clearTimeout(timer)
    }
  }, [query])

  // Only an answer to what is typed now counts; anything else is stale or still on its way.
  const current = result && result.query === query ? result : null

  return (
    <section className="py-4">
      <h2 className="text-xl font-bold">Ara</h2>
      <label htmlFor="user-search" className="sr-only">Kullanıcı ara</label>
      <div className="relative mt-3 mb-4">
        <Search size={18} aria-hidden="true" className="pointer-events-none absolute left-4 top-1/2 -translate-y-1/2 text-muted" />
        <input id="user-search" type="search" value={text} onChange={(event) => setText(event.target.value)}
          placeholder="Kullanıcı adı yaz…" autoComplete="off"
          className="h-11 w-full rounded-full border border-line bg-surface pl-11 pr-4 text-sm placeholder:text-muted focus:border-accent focus:ring-2 focus:ring-accent/25 focus:outline-none" />
      </div>

      {!query ? (
        <EmptyState icon={Search}>Aramak istediğin kullanıcının adını yaz.</EmptyState>
      ) : !current ? (
        <LoadingState text="Aranıyor…" />
      ) : 'error' in current ? (
        <ErrorState message="Arama yapılamadı. Lütfen tekrar dene." />
      ) : current.users.length === 0 ? (
        <EmptyState icon={UserX}>Kullanıcı bulunamadı.</EmptyState>
      ) : (
        <UserList users={current.users} />
      )}
    </section>
  )
}
