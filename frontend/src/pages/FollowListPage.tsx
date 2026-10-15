import { useCallback, useEffect, useState } from 'react'
import { Link, useParams } from 'react-router'
import { api } from '../api/client'
import { UserList, type UserSummary } from '../components/UserRow'
import { useDocumentTitle } from '../lib/useDocumentTitle'

type Kind = 'followers' | 'following'

const COPY: Record<Kind, { title: string; empty: string }> = {
  followers: { title: 'Takipçiler', empty: 'Henüz takipçi yok.' },
  following: { title: 'Takip edilenler', empty: 'Henüz kimseyi takip etmiyor.' },
}

type Loaded =
  | { kind: 'ok'; username: string; users: UserSummary[] }
  | { kind: 'locked'; username: string }
  | { kind: 'not-found' }

async function load(id: number, kind: Kind): Promise<Loaded> {
  const path = { params: { path: { id } } }
  const [profile, list] = await Promise.all([
    api.GET('/api/users/{id}', path),
    kind === 'followers' ? api.GET('/api/users/{id}/followers', path) : api.GET('/api/users/{id}/following', path),
  ])
  if (profile.response.status === 404 || list.response.status === 404) return { kind: 'not-found' }
  if (!profile.data) throw new Error('profile request failed')
  if (list.response.status === 403) return { kind: 'locked', username: profile.data.username }
  if (!list.data) throw new Error('list request failed')
  return { kind: 'ok', username: profile.data.username, users: list.data }
}

export default function FollowListPage({ kind }: { kind: Kind }) {
  const id = Number(useParams().id)
  const validId = Number.isSafeInteger(id) && id > 0
  const [result, setResult] = useState<Loaded | null>(null)
  useDocumentTitle(result && result.kind !== 'not-found' ? `${COPY[kind].title}: ${result.username}` : COPY[kind].title)
  const [failed, setFailed] = useState(false)
  const [reloadToken, setReloadToken] = useState(0)
  const [filter, setFilter] = useState('')

  useEffect(() => {
    if (!validId) return
    let cancelled = false
    void (async () => {
      try {
        const loaded = await load(id, kind)
        if (cancelled) return
        setResult(loaded)
        setFailed(false)
      } catch {
        if (!cancelled) setFailed(true)
      }
    })()
    return () => {
      cancelled = true
    }
  }, [id, kind, validId, reloadToken])

  const retry = useCallback(() => {
    setFailed(false)
    setResult(null)
    setReloadToken((token) => token + 1)
  }, [])

  if (!validId || result?.kind === 'not-found') {
    return (
      <div className="p-6 text-center">
        <p role="alert" className="text-neutral-700">Kullanıcı bulunamadı.</p>
        <Link to="/" className="mt-3 inline-block text-sm underline">Akışa dön</Link>
      </div>
    )
  }
  if (failed) {
    return (
      <div className="p-6 text-center">
        <p role="alert" className="text-red-600">Liste yüklenemedi.</p>
        <button type="button" onClick={retry}
          className="mt-3 rounded-md bg-neutral-900 px-3 py-2 text-sm font-medium text-white">
          Tekrar dene
        </button>
      </div>
    )
  }
  if (!result) return <p className="p-6 text-neutral-500">Yükleniyor…</p>

  const copy = COPY[kind]
  const needle = filter.trim().toLocaleLowerCase('tr')
  const visible = result.kind === 'ok'
    ? result.users.filter((user) => user.username.toLocaleLowerCase('tr').includes(needle))
    : []

  return (
    <section className="py-4">
      <p className="text-sm"><Link to={`/profil/${id}`} className="text-neutral-600 hover:underline">← {result.username}</Link></p>
      <h2 className="mt-1 text-xl font-semibold">{copy.title}</h2>

      {result.kind === 'locked' ? (
        <p className="mt-4 rounded-lg border border-neutral-200 bg-white p-6 text-center text-neutral-600">
          Bu hesabın listelerini görmek için onu takip etmelisin.
        </p>
      ) : result.users.length === 0 ? (
        <p className="p-6 text-center text-neutral-600">{copy.empty}</p>
      ) : (
        <>
          <label htmlFor="list-filter" className="sr-only">Listede ara</label>
          <input id="list-filter" type="search" value={filter} onChange={(event) => setFilter(event.target.value)}
            placeholder="Listede ara…"
            className="mt-3 mb-3 w-full rounded-md border border-neutral-300 px-3 py-2 text-sm" />
          {visible.length === 0
            ? <p className="p-6 text-center text-neutral-600">Eşleşen kullanıcı yok.</p>
            : <UserList users={visible} />}
        </>
      )}
    </section>
  )
}
