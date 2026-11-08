import { useCallback, useEffect, useRef, useState } from 'react'
import { Link, useParams } from 'react-router'
import { api } from '../api/client'
import type { components } from '../api/schema'
import { LoadMore } from '../components/LoadMore'
import { UserList } from '../components/UserRow'
import { useDebouncedValue } from '../lib/useDebouncedValue'
import { useDocumentTitle } from '../lib/useDocumentTitle'

type Entry = components['schemas']['FollowListEntryResponse']
type Kind = 'followers' | 'following'

const PAGE = 30
const DEBOUNCE_MS = 300

const COPY: Record<Kind, { title: string; empty: string }> = {
  followers: { title: 'Takipçiler', empty: 'Henüz takipçi yok.' },
  following: { title: 'Takip edilenler', empty: 'Henüz kimseyi takip etmiyor.' },
}

type Fetched =
  | { state: 'ok'; entries: Entry[] }
  | { state: 'locked' }
  | { state: 'not-found' }

// What the page holds for one (list, search text); `key` says which, so an answer to an older search is never shown.
type View = ({ state: 'failed' } | Fetched) & { key: string; hasMore: boolean }

async function fetchPage(id: number, kind: Kind, query: string, before?: number): Promise<Fetched> {
  const request = { params: { path: { id }, query: { limit: PAGE, before, q: query || undefined } } }
  const { data, response } = kind === 'followers'
    ? await api.GET('/api/users/{id}/followers', request)
    : await api.GET('/api/users/{id}/following', request)
  if (response.status === 404) return { state: 'not-found' }
  if (response.status === 403) return { state: 'locked' }
  if (!data) throw new Error('list request failed')
  return { state: 'ok', entries: data }
}

// The route is the same component for every list; keying it on (kind, id) gives each list a fresh page.
export default function FollowListPage({ kind }: { kind: Kind }) {
  const id = Number(useParams().id)
  return <FollowList key={`${kind}-${id}`} kind={kind} id={id} />
}

function FollowList({ kind, id }: { kind: Kind; id: number }) {
  const validId = Number.isSafeInteger(id) && id > 0
  const copy = COPY[kind]
  const [owner, setOwner] = useState<{ username: string } | 'not-found' | null>(null)
  const [text, setText] = useState('')
  const query = useDebouncedValue(text.trim(), DEBOUNCE_MS)
  const key = `${query}`
  const [view, setView] = useState<View | null>(null)
  const [more, setMore] = useState<'idle' | 'loading' | 'error'>('idle')
  const [hasAny, setHasAny] = useState(false)
  const [reloadToken, setReloadToken] = useState(0)
  const shown = useRef<Entry[]>([])
  useDocumentTitle(owner && owner !== 'not-found' ? `${copy.title}: ${owner.username}` : copy.title)

  // Whose list this is (for the heading and the way back).
  useEffect(() => {
    if (!validId) return
    let cancelled = false
    void (async () => {
      try {
        const { data, response } = await api.GET('/api/users/{id}', { params: { path: { id } } })
        if (cancelled) return
        if (response.status === 404) setOwner('not-found')
        else if (data) setOwner({ username: data.username })
      } catch {
        // the list itself reports its own failure
      }
    })()
    return () => {
      cancelled = true
    }
  }, [id, validId])

  // The first page, again whenever the search text settles on something new.
  useEffect(() => {
    if (!validId) return
    let cancelled = false
    void (async () => {
      try {
        const result = await fetchPage(id, kind, query)
        if (cancelled) return
        if (result.state === 'ok') {
          shown.current = result.entries
          if (query === '' && result.entries.length > 0) setHasAny(true)
        }
        setView({ ...result, key, hasMore: result.state === 'ok' && result.entries.length >= PAGE })
        setMore('idle')
      } catch {
        if (!cancelled) setView({ state: 'failed', key, hasMore: false })
      }
    })()
    return () => {
      cancelled = true
    }
  }, [id, kind, query, key, validId, reloadToken])

  async function loadMore() {
    const last = shown.current[shown.current.length - 1]
    if (more === 'loading' || !last) return
    setMore('loading')
    try {
      const result = await fetchPage(id, kind, query, last.followId)
      if (result.state !== 'ok') throw new Error('list not available')
      const known = new Set(shown.current.map((entry) => entry.followId))
      shown.current = [...shown.current, ...result.entries.filter((entry) => !known.has(entry.followId))]
      setView({ state: 'ok', entries: shown.current, key, hasMore: result.entries.length >= PAGE })
      setMore('idle')
    } catch {
      setMore('error')
    }
  }

  const retry = useCallback(() => {
    setView(null)
    setReloadToken((token) => token + 1)
  }, [])

  if (!validId || owner === 'not-found' || view?.state === 'not-found') {
    return (
      <div className="p-6 text-center">
        <p role="alert" className="text-muted">Kullanıcı bulunamadı.</p>
        <Link to="/" className="mt-3 inline-block text-sm underline">Akışa dön</Link>
      </div>
    )
  }

  const current = view && view.key === key ? view : null
  // Only a list that has someone in it can be searched (so the box is there before anything can be typed in it).
  const showSearch = hasAny

  return (
    <section className="py-4">
      <p className="text-sm">
        <Link to={`/profil/${id}`} className="text-muted hover:underline">← {owner ? owner.username : 'Profil'}</Link>
      </p>
      <h2 className="mt-1 text-xl font-semibold">{copy.title}</h2>

      {current?.state === 'locked' ? (
        <p className="mt-4 rounded-lg border border-line bg-surface p-6 text-center text-muted">
          Bu hesabın listelerini görmek için onu takip etmelisin.
        </p>
      ) : (
        <>
          {showSearch && (
            <>
              <label htmlFor="list-filter" className="sr-only">Listede ara</label>
              <input id="list-filter" type="search" value={text} onChange={(event) => setText(event.target.value)}
                placeholder="Listede ara…" autoComplete="off"
                className="mt-3 mb-3 w-full rounded-md border border-line bg-surface px-3 py-2 text-sm focus:border-accent focus:outline-none" />
            </>
          )}

          {current?.state === 'failed' ? (
            <div className="p-6 text-center">
              <p role="alert" className="text-danger">Liste yüklenemedi.</p>
              <button type="button" onClick={retry}
                className="mt-3 rounded-lg bg-accent hover:opacity-90 px-3 py-2 text-sm font-semibold text-accent-ink">
                Tekrar dene
              </button>
            </div>
          ) : !current ? (
            <p className="p-6 text-center text-muted">{showSearch ? 'Aranıyor…' : 'Yükleniyor…'}</p>
          ) : current.state === 'ok' && current.entries.length === 0 ? (
            <p className="p-6 text-center text-muted">{query ? 'Eşleşen kullanıcı yok.' : copy.empty}</p>
          ) : current.state === 'ok' ? (
            <>
              <UserList users={current.entries} />
              {current.hasMore && <LoadMore onClick={() => void loadMore()} state={more} />}
            </>
          ) : null}
        </>
      )}
    </section>
  )
}
