import { useCallback, useEffect, useRef, useState } from 'react'
import { api } from '../api/client'
import { ForbiddenNotice } from '../auth/routes'
import { AdminTabs } from '../components/AdminTabs'
import { ModerationPostFrame } from '../components/ModerationPostFrame'
import type { Post } from '../components/PostCard'
import { useDocumentTitle } from '../lib/useDocumentTitle'

const LIMIT = 50
// Same reason as the lists: image links are signed and expire, so a broken image refetches the
// queue, but not more often than this.
const IMAGE_REFRESH_MIN_INTERVAL_MS = 30_000

type Loaded = { kind: 'ok'; posts: Post[] } | { kind: 'forbidden' }

async function load(): Promise<Loaded> {
  const { data, response } = await api.GET('/api/admin/moderation/flagged', { params: { query: { limit: LIMIT } } })
  if (response.status === 403) return { kind: 'forbidden' }
  if (!data) throw new Error('queue request failed')
  return { kind: 'ok', posts: data }
}

export default function AdminPage() {
  useDocumentTitle('İnceleme kuyruğu')
  const [posts, setPosts] = useState<Post[]>([])
  const [state, setState] = useState<'loading' | 'error' | 'forbidden' | 'ready'>('loading')
  const [notice, setNotice] = useState<string | null>(null)
  const [reloadToken, setReloadToken] = useState(0)
  const loadedOnce = useRef(false)
  const lastImageRefresh = useRef(0)

  // A failed refetch keeps what is on screen; only the first load shows the error.
  useEffect(() => {
    let cancelled = false
    void (async () => {
      try {
        const result = await load()
        if (cancelled) return
        if (result.kind === 'forbidden') {
          setState('forbidden')
          return
        }
        loadedOnce.current = true
        setPosts(result.posts)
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

  if (state === 'forbidden') return <ForbiddenNotice />
  if (state === 'loading') return <p className="p-6 text-muted">Yükleniyor…</p>
  if (state === 'error') {
    return (
      <div className="p-6 text-center">
        <p role="alert" className="text-danger">İnceleme kuyruğu yüklenemedi.</p>
        <button type="button" onClick={() => { setState('loading'); reload() }}
          className="mt-3 rounded-lg bg-accent hover:opacity-90 px-3 py-2 text-sm font-semibold text-accent-ink">
          Tekrar dene
        </button>
      </div>
    )
  }

  return (
    <section className="py-4">
      <h2 className="text-xl font-semibold">İnceleme kuyruğu</h2>
      <AdminTabs />
      <p className="mt-1 text-sm text-muted">
        {posts.length === 0 ? 'Bekleyen gönderi yok.' : `${posts.length} gönderi karar bekliyor (en eskisi üstte).`}
        {posts.length >= LIMIT && ` İlk ${LIMIT} gönderi gösteriliyor.`}
      </p>
      {notice && <p role="status" className="mt-3 rounded-md bg-subtle px-3 py-2 text-sm">{notice}</p>}

      {posts.length === 0 ? (
        <p className="p-6 text-center text-muted">İncelenecek gönderi yok.</p>
      ) : (
        <ul className="mt-4 space-y-4">
          {posts.map((post) => (
            <ReviewCard key={post.id} post={post} onImageError={handleImageError}
              onDecided={(message) => {
                setPosts((current) => current.filter((item) => item.id !== post.id))
                setNotice(message)
              }} />
          ))}
        </ul>
      )}
    </section>
  )
}

function ReviewCard({ post, onDecided, onImageError }: {
  post: Post
  onDecided: (message: string) => void
  onImageError: () => void
}) {
  const [pending, setPending] = useState(false)
  const [confirmingReject, setConfirmingReject] = useState(false)
  const [error, setError] = useState<string | null>(null)

  async function decide(action: 'approve' | 'reject') {
    if (pending) return
    setPending(true)
    setError(null)
    try {
      const path = { params: { path: { id: post.id } } }
      const { response } = action === 'approve'
        ? await api.POST('/api/admin/moderation/posts/{id}/approve', path)
        : await api.POST('/api/admin/moderation/posts/{id}/reject', path)
      if (response.ok) {
        onDecided(action === 'approve' ? 'Gönderi yayınlandı.' : 'Gönderi reddedildi ve yazarına bildirildi.')
      } else if (response.status === 409 || response.status === 404) {
        // Someone else decided first (or the post is gone): there is nothing left to decide.
        onDecided('Bu gönderi zaten karara bağlanmış.')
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
      {confirmingReject ? (
        <div className="mt-3 rounded-md border border-danger/40 bg-danger/10 p-3 text-sm">
          <p>Gönderi kaldırılacak ve yazarına bildirim gidecek. Emin misin?</p>
          <div className="mt-2 flex gap-2">
            <button type="button" disabled={pending} onClick={() => void decide('reject')}
              className="rounded-md bg-red-600 px-3 py-1.5 font-medium text-white disabled:opacity-50">
              Evet, reddet
            </button>
            <button type="button" disabled={pending} onClick={() => setConfirmingReject(false)}
              className="rounded-md border border-line px-3 py-1.5 font-medium disabled:opacity-50">
              Vazgeç
            </button>
          </div>
        </div>
      ) : (
        <div className="mt-3 flex gap-2">
          <button type="button" disabled={pending} onClick={() => void decide('approve')}
            aria-label={`${post.authorUsername} gönderisini yayınla`}
            className="rounded-lg bg-accent hover:opacity-90 px-3 py-1.5 text-sm font-semibold text-accent-ink disabled:opacity-50">
            Yayınla
          </button>
          <button type="button" disabled={pending} onClick={() => setConfirmingReject(true)}
            aria-label={`${post.authorUsername} gönderisini reddet`}
            className="rounded-md border border-line px-3 py-1.5 text-sm font-medium disabled:opacity-50">
            Reddet
          </button>
        </div>
      )}
      {error && <p role="alert" className="mt-2 text-sm text-danger">{error}</p>}
    </ModerationPostFrame>
  )
}
