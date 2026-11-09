import { useCallback, useEffect, useRef, useState, type FormEvent } from 'react'
import { ImageOff } from 'lucide-react'
import { Link, useParams } from 'react-router'
import { api } from '../api/client'
import { toApiError } from '../api/errors'
import type { components } from '../api/schema'
import { buttonClass } from '../components/ui/button'
import { Avatar } from '../components/ui/Avatar'
import { EmptyState, ErrorState, LoadingState } from '../components/ui/states'
import { LoadMore } from '../components/LoadMore'
import { PostCard, type Post } from '../components/PostCard'
import { formatRelativeTime } from '../lib/relativeTime'
import { useDocumentTitle } from '../lib/useDocumentTitle'

type Comment = components['schemas']['CommentResponse']

const MAX_COMMENT_LENGTH = 2200
const COMMENTS_PAGE = 20
// The API never returns more than this in one answer.
const MAX_LOADED = 100
// Same reason as the lists: the signed image link expires, so a broken image
// refetches the post, but not more often than this.
const IMAGE_REFRESH_MIN_INTERVAL_MS = 30_000

type Loaded = { post: Post; comments: Comment[] }

async function loadDetail(id: number, commentLimit: number): Promise<Loaded | 'not-found'> {
  const [postResult, commentsResult] = await Promise.all([
    api.GET('/api/posts/{id}', { params: { path: { id } } }),
    api.GET('/api/posts/{id}/comments', { params: { path: { id }, query: { limit: commentLimit } } }),
  ])
  // A hidden post and a missing one are both 404; the page does not tell them apart.
  if (postResult.response.status === 404 || commentsResult.response.status === 404) return 'not-found'
  if (!postResult.data || !commentsResult.data) throw new Error('post request failed')
  return { post: postResult.data, comments: commentsResult.data }
}

export default function PostDetailPage() {
  const id = Number(useParams().id)
  const validId = Number.isSafeInteger(id) && id > 0
  const [state, setState] = useState<'loading' | 'error' | 'not-found' | 'ready'>('loading')
  const [post, setPost] = useState<Post | null>(null)
  const [comments, setComments] = useState<Comment[]>([])
  const [hasOlder, setHasOlder] = useState(false)
  const [older, setOlder] = useState<'idle' | 'loading' | 'error'>('idle')
  const shownComments = useRef<Comment[]>([])
  useDocumentTitle(post ? `${post.authorUsername} gönderisi` : 'Gönderi')
  const [reloadToken, setReloadToken] = useState(0)
  const loadedFor = useRef<number | null>(null)
  const lastImageRefresh = useRef(0)

  // The first load and later refetches share this effect. A refetch that fails
  // keeps what is already on screen; only a first load shows the error.
  useEffect(() => {
    if (!validId) return
    let cancelled = false
    // A refetch asks for as many comments as are shown (up to the API's limit), so it keeps the older ones opened.
    const limit = loadedFor.current === id ? Math.min(Math.max(COMMENTS_PAGE, shownComments.current.length), MAX_LOADED) : COMMENTS_PAGE
    void (async () => {
      try {
        const result = await loadDetail(id, limit)
        if (cancelled) return
        if (result === 'not-found') {
          setState('not-found')
          return
        }
        loadedFor.current = id
        setPost(result.post)
        shownComments.current = result.comments
        setComments(result.comments)
        setHasOlder(result.comments.length >= limit)
        setOlder('idle')
        setState('ready')
      } catch {
        if (!cancelled && loadedFor.current !== id) setState('error')
      }
    })()
    return () => {
      cancelled = true
    }
  }, [id, validId, reloadToken])

  const reload = useCallback(() => setReloadToken((token) => token + 1), [])

  async function loadOlder() {
    const first = shownComments.current[0]
    if (older === 'loading' || !first) return
    setOlder('loading')
    try {
      const { data } = await api.GET('/api/posts/{id}/comments', {
        params: { path: { id }, query: { limit: COMMENTS_PAGE, before: first.id } },
      })
      if (!data) throw new Error('comments request failed')
      const known = new Set(shownComments.current.map((comment) => comment.id))
      shownComments.current = [...data.filter((comment) => !known.has(comment.id)), ...shownComments.current]
      setComments(shownComments.current)
      setHasOlder(data.length >= COMMENTS_PAGE)
      setOlder('idle')
    } catch {
      setOlder('error')
    }
  }
  const handleImageError = useCallback(() => {
    const now = Date.now()
    if (now - lastImageRefresh.current < IMAGE_REFRESH_MIN_INTERVAL_MS) return
    lastImageRefresh.current = now
    reload()
  }, [reload])

  if (!validId || state === 'not-found') {
    return (
      <EmptyState icon={ImageOff}>
        <p role="alert">Gönderi bulunamadı.</p>
        <Link to="/" className={`${buttonClass({ variant: 'secondary', size: 'sm' })} mt-4`}>Akışa dön</Link>
      </EmptyState>
    )
  }
  if (state === 'loading') return <LoadingState />
  if (state === 'error' || !post) {
    return <ErrorState message="Gönderi yüklenemedi." onRetry={() => { setState('loading'); setReloadToken((t) => t + 1) }} />
  }

  return (
    <section className="py-4">
      <h2 className="sr-only">Gönderi</h2>
      <PostCard post={post} onChange={setPost} onStale={reload} onImageError={handleImageError}>
      <CommentSection
        postId={post.id}
        canComment={post.status === 'PUBLISHED'}
        comments={comments}
        hasOlder={hasOlder}
        older={older}
        onLoadOlder={() => void loadOlder()}
        onAdded={(comment) => {
          shownComments.current = [...shownComments.current, comment]
          setComments(shownComments.current)
          setPost((current) => (current ? { ...current, commentCount: current.commentCount + 1 } : current))
        }}
      />
      </PostCard>
    </section>
  )
}

function CommentSection({ postId, canComment, comments, hasOlder, older, onLoadOlder, onAdded }: {
  postId: number
  canComment: boolean
  comments: Comment[]
  hasOlder: boolean
  older: 'idle' | 'loading' | 'error'
  onLoadOlder: () => void
  onAdded: (comment: Comment) => void
}) {
  const [body, setBody] = useState('')
  const [sending, setSending] = useState(false)
  const [error, setError] = useState<string | null>(null)

  async function submit(event: FormEvent) {
    event.preventDefault()
    const trimmed = body.trim()
    if (!trimmed || sending) return
    setSending(true)
    setError(null)
    try {
      const { data, error: failure, response } = await api.POST('/api/posts/{id}/comments', {
        params: { path: { id: postId } },
        body: { body: trimmed },
      })
      if (data) {
        onAdded(data)
        setBody('')
      } else if (response.status === 400) {
        // A validation failure names the field; any other 400 (the post is not published) is not about the text.
        setError(Object.keys(toApiError(400, failure).fieldErrors).length > 0
          ? `Yorum 1-${MAX_COMMENT_LENGTH} karakter olmalı.`
          : 'Bu gönderiye şu an yorum yapılamıyor.')
      } else {
        setError('Yorum gönderilemedi. Lütfen tekrar dene.')
      }
    } catch {
      setError('Yorum gönderilemedi. Lütfen tekrar dene.')
    } finally {
      setSending(false)
    }
  }

  return (
    <section aria-label="Yorumlar" className="border-t border-line px-4 py-3">
      {hasOlder && <LoadMore onClick={onLoadOlder} state={older} label="Önceki yorumları göster" />}
      {comments.length === 0 ? (
        <p className="text-sm text-muted">Henüz yorum yok. İlk yorumu sen yaz.</p>
      ) : (
        <ul className="space-y-3">
          {comments.map((comment) => (
            <li key={comment.id} className="flex gap-2.5 text-sm">
              <Avatar name={comment.authorUsername} id={comment.userId} size="xs" />
              <div className="min-w-0 flex-1">
                <Link to={`/profil/${comment.userId}`} className="font-semibold hover:underline">{comment.authorUsername}</Link> {comment.body}
                <time dateTime={comment.createdAt} className="ml-2 text-xs text-muted">
                  {formatRelativeTime(comment.createdAt)}
                </time>
              </div>
            </li>
          ))}
        </ul>
      )}

      {canComment ? (
        <form onSubmit={(event) => void submit(event)} className="mt-4 flex items-center gap-2">
          <label htmlFor="comment-body" className="sr-only">Yorum yaz</label>
          <input id="comment-body" value={body} onChange={(event) => setBody(event.target.value)}
            maxLength={MAX_COMMENT_LENGTH} placeholder="Yorum ekle…"
            className="h-10 min-w-0 flex-1 rounded-full border border-line bg-canvas px-4 text-sm placeholder:text-muted focus:border-accent focus:ring-2 focus:ring-accent/25 focus:outline-none" />
          <button type="submit" disabled={sending || body.trim() === ''}
            className={buttonClass({ variant: 'primary', size: 'sm' })}>
            Gönder
          </button>
        </form>
      ) : (
        <p className="mt-4 text-sm text-muted">Gönderi yayınlanana kadar yorum yapılamaz.</p>
      )}
      {error && <p role="alert" className="mt-2 text-sm text-danger">{error}</p>}
    </section>
  )
}
