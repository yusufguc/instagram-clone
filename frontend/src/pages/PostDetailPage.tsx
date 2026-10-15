import { useCallback, useEffect, useRef, useState, type FormEvent } from 'react'
import { Link, useParams } from 'react-router'
import { api } from '../api/client'
import type { components } from '../api/schema'
import { PostCard, type Post } from '../components/PostCard'
import { formatRelativeTime } from '../lib/relativeTime'
import { useDocumentTitle } from '../lib/useDocumentTitle'

type Comment = components['schemas']['CommentResponse']

const MAX_COMMENT_LENGTH = 2200
// Same reason as the lists: the signed image link expires, so a broken image
// refetches the post, but not more often than this.
const IMAGE_REFRESH_MIN_INTERVAL_MS = 30_000

type Loaded = { post: Post; comments: Comment[] }

async function loadDetail(id: number): Promise<Loaded | 'not-found'> {
  const params = { params: { path: { id } } }
  const [postResult, commentsResult] = await Promise.all([
    api.GET('/api/posts/{id}', params),
    api.GET('/api/posts/{id}/comments', params),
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
  useDocumentTitle(post ? `${post.authorUsername} gönderisi` : 'Gönderi')
  const [reloadToken, setReloadToken] = useState(0)
  const loadedFor = useRef<number | null>(null)
  const lastImageRefresh = useRef(0)

  // The first load and later refetches share this effect. A refetch that fails
  // keeps what is already on screen; only a first load shows the error.
  useEffect(() => {
    if (!validId) return
    let cancelled = false
    void (async () => {
      try {
        const result = await loadDetail(id)
        if (cancelled) return
        if (result === 'not-found') {
          setState('not-found')
          return
        }
        loadedFor.current = id
        setPost(result.post)
        setComments(result.comments)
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
  const handleImageError = useCallback(() => {
    const now = Date.now()
    if (now - lastImageRefresh.current < IMAGE_REFRESH_MIN_INTERVAL_MS) return
    lastImageRefresh.current = now
    reload()
  }, [reload])

  if (!validId || state === 'not-found') {
    return (
      <div className="p-6 text-center">
        <p role="alert" className="text-neutral-700">Gönderi bulunamadı.</p>
        <Link to="/" className="mt-3 inline-block text-sm underline">Akışa dön</Link>
      </div>
    )
  }
  if (state === 'loading') return <p className="p-6 text-neutral-500">Yükleniyor…</p>
  if (state === 'error' || !post) {
    return (
      <div className="p-6 text-center">
        <p role="alert" className="text-red-600">Gönderi yüklenemedi.</p>
        <button type="button" onClick={() => { setState('loading'); setReloadToken((t) => t + 1) }}
          className="mt-3 rounded-md bg-neutral-900 px-3 py-2 text-sm font-medium text-white">
          Tekrar dene
        </button>
      </div>
    )
  }

  return (
    <section className="space-y-4 py-4">
      <h2 className="sr-only">Gönderi</h2>
      <PostCard post={post} onChange={setPost} onStale={reload} onImageError={handleImageError} />
      <CommentSection
        postId={post.id}
        comments={comments}
        onAdded={(comment) => {
          setComments((current) => [...current, comment])
          setPost((current) => (current ? { ...current, commentCount: current.commentCount + 1 } : current))
        }}
      />
    </section>
  )
}

function CommentSection({ postId, comments, onAdded }: {
  postId: number
  comments: Comment[]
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
      const { data, response } = await api.POST('/api/posts/{id}/comments', {
        params: { path: { id: postId } },
        body: { body: trimmed },
      })
      if (data) {
        onAdded(data)
        setBody('')
      } else if (response.status === 400) {
        setError(`Yorum 1-${MAX_COMMENT_LENGTH} karakter olmalı.`)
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
    <section aria-label="Yorumlar" className="rounded-lg border border-neutral-200 bg-white p-4">
      {comments.length === 0 ? (
        <p className="text-sm text-neutral-500">Henüz yorum yok. İlk yorumu sen yaz.</p>
      ) : (
        <ul className="space-y-3">
          {comments.map((comment) => (
            <li key={comment.id} className="text-sm">
              <Link to={`/profil/${comment.userId}`} className="font-semibold hover:underline">{comment.authorUsername}</Link> {comment.body}
              <time dateTime={comment.createdAt} className="ml-2 text-xs text-neutral-500">
                {formatRelativeTime(comment.createdAt)}
              </time>
            </li>
          ))}
        </ul>
      )}

      <form onSubmit={(event) => void submit(event)} className="mt-4 flex gap-2">
        <label htmlFor="comment-body" className="sr-only">Yorum yaz</label>
        <input id="comment-body" value={body} onChange={(event) => setBody(event.target.value)}
          maxLength={MAX_COMMENT_LENGTH} placeholder="Yorum ekle…"
          className="min-w-0 flex-1 rounded-md border border-neutral-300 px-3 py-2 text-sm" />
        <button type="submit" disabled={sending || body.trim() === ''}
          className="rounded-md bg-neutral-900 px-3 py-2 text-sm font-medium text-white disabled:opacity-50">
          Gönder
        </button>
      </form>
      {error && <p role="alert" className="mt-2 text-sm text-red-600">{error}</p>}
    </section>
  )
}
