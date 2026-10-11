import { useCallback, useEffect, useRef, useState, type ReactNode } from 'react'
import { PostCard, type Post } from '../components/PostCard'

type PostListViewProps = {
  /** Must be a stable function (defined outside the component): a new one refetches. */
  load: () => Promise<Post[]>
  empty: ReactNode
}

// Image links are signed and expire (an hour), so a page left open eventually
// shows broken pictures. One failed image is enough to refetch the list for fresh
// links, but not more often than this, or every expired image would refetch.
const IMAGE_REFRESH_MIN_INTERVAL_MS = 30_000

export function PostListView({ load, empty }: PostListViewProps) {
  const [posts, setPosts] = useState<Post[]>([])
  const [status, setStatus] = useState<'loading' | 'error' | 'ready'>('loading')
  const [reloadToken, setReloadToken] = useState(0)
  const loadedOnce = useRef(false)
  const lastImageRefresh = useRef(0)

  useEffect(() => {
    let cancelled = false
    void (async () => {
      try {
        const loaded = await load()
        if (cancelled) return
        loadedOnce.current = true
        setPosts(loaded)
        setStatus('ready')
      } catch {
        // A failed refetch keeps what is already on screen; only a first load shows the error.
        if (!cancelled && !loadedOnce.current) setStatus('error')
      }
    })()
    return () => {
      cancelled = true
    }
  }, [load, reloadToken])

  const reload = useCallback(() => setReloadToken((token) => token + 1), [])

  const handleImageError = useCallback(() => {
    const now = Date.now()
    if (now - lastImageRefresh.current < IMAGE_REFRESH_MIN_INTERVAL_MS) return
    lastImageRefresh.current = now
    reload()
  }, [reload])

  const replace = useCallback((updated: Post) => {
    setPosts((current) => current.map((post) => (post.id === updated.id ? updated : post)))
  }, [])

  if (status === 'loading') {
    return <p className="p-6 text-neutral-500">Yükleniyor…</p>
  }
  if (status === 'error') {
    return (
      <div className="p-6 text-center">
        <p role="alert" className="text-red-600">Gönderiler yüklenemedi.</p>
        <button type="button" onClick={() => { setStatus('loading'); reload() }}
          className="mt-3 rounded-md bg-neutral-900 px-3 py-2 text-sm font-medium text-white">
          Tekrar dene
        </button>
      </div>
    )
  }
  if (posts.length === 0) {
    return <p className="p-6 text-center text-neutral-600">{empty}</p>
  }
  return (
    <div className="space-y-4 py-4">
      {posts.map((post) => (
        <PostCard key={post.id} post={post} onChange={replace} onStale={reload} onImageError={handleImageError} />
      ))}
    </div>
  )
}
