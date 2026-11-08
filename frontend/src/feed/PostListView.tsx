import { useCallback, useEffect, useRef, useState, type ReactNode } from 'react'
import { ImageOff } from 'lucide-react'
import { LoadMore } from '../components/LoadMore'
import { PostCard, type Post } from '../components/PostCard'
import type { Page } from './loaders'

type PostListViewProps = {
  /** Must be a stable function (defined outside the component): a new one refetches. */
  load: (page: Page) => Promise<Post[]>
  empty: ReactNode
  pageSize?: number
  /**
   * append: the next page is "older than the last post shown" and is added below.
   * grow: there is no cursor, so more means a longer list from the top, replacing the shown one.
   */
  mode?: 'append' | 'grow'
}

// The API never returns more than this in one answer.
const MAX_LOADED = 100

// Image links are signed and expire (an hour), so a page left open eventually
// shows broken pictures. One failed image is enough to refetch the list for fresh
// links, but not more often than this, or every expired image would refetch.
const IMAGE_REFRESH_MIN_INTERVAL_MS = 30_000

export function PostListView({ load, empty, pageSize = 20, mode = 'append' }: PostListViewProps) {
  const [posts, setPosts] = useState<Post[]>([])
  const [status, setStatus] = useState<'loading' | 'error' | 'ready'>('loading')
  const [hasMore, setHasMore] = useState(false)
  const [more, setMore] = useState<'idle' | 'loading' | 'error'>('idle')
  const [reloadToken, setReloadToken] = useState(0)
  const loadedOnce = useRef(false)
  const lastImageRefresh = useRef(0)
  // What is on screen and how much was asked for to get it, so a refresh can ask for the same amount.
  const shown = useRef<{ posts: Post[]; requested: number }>({ posts: [], requested: pageSize })

  // First load and refreshes. A refresh asks for as many posts as are shown (up to the API's limit),
  // so fresh image links do not throw away the pages the user already scrolled through.
  useEffect(() => {
    let cancelled = false
    const limit = Math.min(Math.max(pageSize, shown.current.posts.length), MAX_LOADED)
    void (async () => {
      try {
        const loaded = await load({ limit })
        if (cancelled) return
        loadedOnce.current = true
        shown.current = { posts: loaded, requested: limit }
        setPosts(loaded)
        setHasMore(loaded.length >= limit && (mode === 'append' || limit < MAX_LOADED))
        setMore('idle')
        setStatus('ready')
      } catch {
        // A failed refetch keeps what is already on screen; only a first load shows the error.
        if (!cancelled && !loadedOnce.current) setStatus('error')
      }
    })()
    return () => {
      cancelled = true
    }
  }, [load, reloadToken, pageSize, mode])

  const reload = useCallback(() => setReloadToken((token) => token + 1), [])

  const handleImageError = useCallback(() => {
    const now = Date.now()
    if (now - lastImageRefresh.current < IMAGE_REFRESH_MIN_INTERVAL_MS) return
    lastImageRefresh.current = now
    reload()
  }, [reload])

  const replace = useCallback((updated: Post) => {
    setPosts((current) => {
      const next = current.map((post) => (post.id === updated.id ? updated : post))
      shown.current = { ...shown.current, posts: next }
      return next
    })
  }, [])

  async function loadMore() {
    if (more === 'loading') return
    setMore('loading')
    try {
      if (mode === 'append') {
        const last = shown.current.posts[shown.current.posts.length - 1]
        const next = await load({ limit: pageSize, before: last.id })
        const known = new Set(shown.current.posts.map((post) => post.id))
        const merged = [...shown.current.posts, ...next.filter((post) => !known.has(post.id))]
        shown.current = { posts: merged, requested: shown.current.requested }
        setPosts(merged)
        setHasMore(next.length >= pageSize)
      } else {
        const limit = Math.min(shown.current.requested + pageSize, MAX_LOADED)
        const longer = await load({ limit })
        shown.current = { posts: longer, requested: limit }
        setPosts(longer)
        setHasMore(longer.length >= limit && limit < MAX_LOADED)
      }
      setMore('idle')
    } catch {
      setMore('error')
    }
  }

  if (status === 'loading') {
    return (
      <div role="status" className="space-y-4 py-4">
        <span className="sr-only">Yükleniyor…</span>
        {[0, 1].map((i) => (
          <div key={i} aria-hidden="true" className="animate-pulse overflow-hidden rounded-2xl border border-line bg-surface">
            <div className="flex items-center gap-3 px-4 py-3">
              <div className="size-8 rounded-full bg-subtle" />
              <div className="h-3 w-28 rounded bg-subtle" />
            </div>
            <div className="aspect-square w-full bg-subtle" />
            <div className="space-y-2 px-4 py-3">
              <div className="h-4 w-20 rounded bg-subtle" />
              <div className="h-3 w-2/3 rounded bg-subtle" />
            </div>
          </div>
        ))}
      </div>
    )
  }
  if (status === 'error') {
    return (
      <div className="my-6 rounded-2xl border border-line bg-surface p-8 text-center">
        <p role="alert" className="text-danger">Gönderiler yüklenemedi.</p>
        <button type="button" onClick={() => { setStatus('loading'); reload() }}
          className="mt-4 rounded-lg bg-accent px-4 py-2 text-sm font-semibold text-accent-ink hover:opacity-90 disabled:opacity-50">
          Tekrar dene
        </button>
      </div>
    )
  }
  if (posts.length === 0) {
    return (
      <div className="my-6 flex flex-col items-center gap-3 rounded-2xl border border-line bg-surface p-8 text-center">
        <ImageOff size={40} aria-hidden="true" className="text-muted" />
        <p className="text-muted">{empty}</p>
      </div>
    )
  }
  return (
    <div className="space-y-4 py-4">
      {posts.map((post) => (
        <PostCard key={post.id} post={post} onChange={replace} onStale={reload} onImageError={handleImageError} />
      ))}
      {hasMore && <LoadMore onClick={() => void loadMore()} state={more} />}
    </div>
  )
}
