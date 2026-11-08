import { useEffect, useState } from 'react'
import { api } from '../api/client'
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
      <h2 className="text-xl font-semibold">Ara</h2>
      <label htmlFor="user-search" className="sr-only">Kullanıcı ara</label>
      <input id="user-search" type="search" value={text} onChange={(event) => setText(event.target.value)}
        placeholder="Kullanıcı adı yaz…" autoComplete="off"
        className="mt-3 mb-3 w-full rounded-md border border-line bg-surface px-3 py-2 text-sm focus:border-accent focus:outline-none" />

      {!query ? (
        <p className="p-6 text-center text-muted">Aramak istediğin kullanıcının adını yaz.</p>
      ) : !current ? (
        <p className="p-6 text-center text-muted">Aranıyor…</p>
      ) : 'error' in current ? (
        <p role="alert" className="p-6 text-center text-danger">Arama yapılamadı. Lütfen tekrar dene.</p>
      ) : current.users.length === 0 ? (
        <p className="p-6 text-center text-muted">Kullanıcı bulunamadı.</p>
      ) : (
        <UserList users={current.users} />
      )}
    </section>
  )
}
