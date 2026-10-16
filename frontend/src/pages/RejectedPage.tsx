import { useCallback, useEffect, useRef, useState } from 'react'
import { api } from '../api/client'
import { AdminTabs } from '../components/AdminTabs'
import { LoadMore } from '../components/LoadMore'
import { ModerationPostFrame } from '../components/ModerationPostFrame'
import type { Post } from '../components/PostCard'
import { ForbiddenNotice } from '../auth/routes'
import { useDocumentTitle } from '../lib/useDocumentTitle'

const PAGE = 30
// The API never returns more than this in one answer.
const MAX_LOADED = 100
const IMAGE_REFRESH_MIN_INTERVAL_MS = 30_000

type Loaded = { kind: 'ok'; posts: Post[] } | { kind: 'forbidden' }

async function load(limit: number, before?: number): Promise<Loaded> {
  const { data, response } = await api.GET('/api/admin/moderation/rejected', { params: { query: { limit, before } } })
  if (response.status === 403) return { kind: 'forbidden' }
  if (!data) throw new Error('rejected request failed')
  return { kind: 'ok', posts: data }
}

export default function RejectedPage() {
  useDocumentTitle('Reddedilenler')
  const [posts, setPosts] = useState<Post[]>([])
  const [state, setState] = useState<'loading' | 'error' | 'forbidden' | 'ready'>('loading')
  const [hasMore, setHasMore] = useState(false)
  const [more, setMore] = useState<'idle' | 'loading' | 'error'>('idle')
  const [notice, setNotice] = useState<string | null>(null)
  const [reloadToken, setReloadToken] = useState(0)
  const loadedOnce = useRef(false)
  const lastImageRefresh = useRef(0)
  const shown = useRef<Post[]>([])

  // First load and refreshes; a refresh asks for as many posts as are shown so opened pages are kept.
  useEffect(() => {
    let cancelled = false
    const limit = Math.min(Math.max(PAGE, shown.current.length), MAX_LOADED)
    void (async () => {
      try {
        const result = await load(limit)
        if (cancelled) return
        if (result.kind === 'forbidden') {
          setState('forbidden')
          return
        }
        loadedOnce.current = true
        shown.current = result.posts
        setPosts(result.posts)
        setHasMore(result.posts.length >= limit)
        setMore('idle')
        setState('ready')
      } catch {
        if (!cancelled && !loadedOnce.current) setState('error')
      }
    })()
    return () => {
      cancelled = true
    }
  }, [reloadToken])

  const reload = useCallback(() => setReloadToken((token) => token + 1), [])
  const handleImageError = useCallback(() => {
    const now = Date.now()
    if (now - lastImageRefresh.current < IMAGE_REFRESH_MIN_INTERVAL_MS) return
    lastImageRefresh.current = now
    reload()
  }, [reload])

  async function loadMore() {
    const last = shown.current[shown.current.length - 1]
    if (more === 'loading' || !last) return
    setMore('loading')
    try {
      const result = await load(PAGE, last.id)
      if (result.kind === 'forbidden') {
        setState('forbidden')
        return
      }
      const known = new Set(shown.current.map((post) => post.id))
      const merged = [...shown.current, ...result.posts.filter((post) => !known.has(post.id))]
      shown.current = merged
      setPosts(merged)
      setHasMore(result.posts.length >= PAGE)
      setMore('idle')
    } catch {
      setMore('error')
    }
  }

  if (state === 'forbidden') return <ForbiddenNotice />
  if (state === 'loading') return <p className="p-6 text-neutral-500">Yükleniyor…</p>
  if (state === 'error') {
    return (
      <div className="p-6 text-center">
        <p role="alert" className="text-red-600">Reddedilen gönderiler yüklenemedi.</p>
        <button type="button" onClick={() => { setState('loading'); reload() }}
          className="mt-3 rounded-md bg-neutral-900 px-3 py-2 text-sm font-medium text-white">
          Tekrar dene
        </button>
      </div>
    )
  }

  return (
    <section className="py-4">
      <h2 className="text-xl font-semibold">Reddedilenler</h2>
      <AdminTabs />
      <p className="mt-2 text-sm text-neutral-600">
        Modelin ve adminlerin reddettiği gönderiler, en yenisi üstte. Yanlış bir ret varsa yeniden yayınlayabilirsin.
      </p>
      {notice && <p role="status" className="mt-3 rounded-md bg-neutral-100 px-3 py-2 text-sm">{notice}</p>}

      {posts.length === 0 ? (
        <p className="p-6 text-center text-neutral-600">Reddedilmiş gönderi yok.</p>
      ) : (
        <>
          <ul className="mt-4 space-y-4">
            {posts.map((post) => (
              <RestoreCard key={post.id} post={post} onImageError={handleImageError}
                onDone={(message) => {
                  shown.current = shown.current.filter((item) => item.id !== post.id)
                  setPosts(shown.current)
                  setNotice(message)
                }} />
            ))}
          </ul>
          {hasMore && <LoadMore onClick={() => void loadMore()} state={more} />}
        </>
      )}
    </section>
  )
}

function RestoreCard({ post, onDone, onImageError }: {
  post: Post
  onDone: (message: string) => void
  onImageError: () => void
}) {
  const [pending, setPending] = useState(false)
  const [confirming, setConfirming] = useState(false)
  const [error, setError] = useState<string | null>(null)

  async function restore() {
    if (pending) return
    setPending(true)
    setError(null)
    try {
      const { response } = await api.POST('/api/admin/moderation/posts/{id}/restore', { params: { path: { id: post.id } } })
      if (response.ok) {
        onDone('Gönderi yeniden yayınlandı ve yazarına bildirildi.')
      } else if (response.status === 409 || response.status === 404) {
        // Someone else restored it first (or it is no longer rejected): nothing left to undo.
        onDone('Bu gönderi artık reddedilmiş durumda değil.')
      } else {
        setError('İşlem tamamlanamadı. Lütfen tekrar dene.')
      }
    } catch {
      setError('İşlem tamamlanamadı. Lütfen tekrar dene.')
    } finally {
      setPending(false)
    }
  }

  return (
    <ModerationPostFrame post={post} onImageError={onImageError}>
      {confirming ? (
        <div className="mt-3 rounded-md border border-neutral-300 bg-neutral-50 p-3 text-sm">
          <p>Gönderi herkese açık olarak yayınlanacak ve yazarına bildirim gidecek. Emin misin?</p>
          <div className="mt-2 flex gap-2">
            <button type="button" disabled={pending} onClick={() => void restore()}
              className="rounded-md bg-neutral-900 px-3 py-1.5 font-medium text-white disabled:opacity-50">
              Evet, yayınla
            </button>
            <button type="button" disabled={pending} onClick={() => setConfirming(false)}
              className="rounded-md border border-neutral-300 px-3 py-1.5 font-medium disabled:opacity-50">
              Vazgeç
            </button>
          </div>
        </div>
      ) : (
        <div className="mt-3">
          <button type="button" onClick={() => setConfirming(true)}
            aria-label={`${post.authorUsername} gönderisini yeniden yayınla`}
            className="rounded-md border border-neutral-300 px-3 py-1.5 text-sm font-medium">
            Yeniden yayınla
          </button>
        </div>
      )}
      {error && <p role="alert" className="mt-2 text-sm text-red-600">{error}</p>}
    </ModerationPostFrame>
  )
}
