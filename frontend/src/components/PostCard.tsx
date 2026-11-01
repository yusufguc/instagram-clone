import { useState } from 'react'
import { Link } from 'react-router'
import { api } from '../api/client'
import type { components } from '../api/schema'
import { formatRelativeTime } from '../lib/relativeTime'

export type Post = components['schemas']['PostResponse']

type PostCardProps = {
  post: Post
  /** Replaces this post in the list that owns it. */
  onChange: (post: Post) => void
  /** The server disagrees with what we showed (409/404): the list should refetch. */
  onStale: () => void
  onImageError: () => void
}

function HeartIcon({ filled }: { filled: boolean }) {
  return (
    <svg viewBox="0 0 24 24" width="24" height="24" aria-hidden="true" fill={filled ? 'currentColor' : 'none'}
      stroke="currentColor" strokeWidth="2" strokeLinejoin="round">
      <path d="M12 21s-7.5-4.6-9.6-9.2C.9 8.4 2.6 4.5 6.3 4.5c2.1 0 3.8 1.2 5.7 3.3 1.9-2.1 3.6-3.3 5.7-3.3 3.7 0 5.4 3.9 3.9 7.3C19.5 16.4 12 21 12 21z" />
    </svg>
  )
}

export function PostCard({ post, onChange, onStale, onImageError }: PostCardProps) {
  const [pending, setPending] = useState(false)
  const [error, setError] = useState<string | null>(null)
  // The server refuses a like on a post that is not published (its author can see it); taking a like back is always allowed.
  const likeBlocked = post.status !== 'PUBLISHED' && !post.likedByMe

  async function toggleLike() {
    if (pending) return
    const before = post
    const wasLiked = before.likedByMe
    setPending(true)
    setError(null)
    // Show the result at once, then settle it with what the server says.
    onChange({ ...before, likedByMe: !wasLiked, likeCount: before.likeCount + (wasLiked ? -1 : 1) })

    const failed = () => {
      onChange(before)
      setError('Beğeni kaydedilemedi. Lütfen tekrar dene.')
    }
    try {
      const request = { params: { path: { id: before.id } } }
      const { data, response } = wasLiked
        ? await api.DELETE('/api/posts/{id}/like', request)
        : await api.POST('/api/posts/{id}/like', request)
      if (data) {
        onChange({ ...before, likedByMe: data.liked, likeCount: data.likeCount })
      } else if (response.status === 409 || response.status === 404) {
        onStale()
      } else {
        failed()
      }
    } catch {
      failed()
    } finally {
      setPending(false)
    }
  }

  return (
    <article className="overflow-hidden rounded-lg border border-neutral-200 bg-white">
      <header className="flex items-baseline justify-between px-4 py-3">
        <Link to={`/profil/${post.userId}`} className="font-semibold hover:underline">{post.authorUsername}</Link>
        <time dateTime={post.createdAt} className="text-xs text-neutral-500">
          {formatRelativeTime(post.createdAt)}
        </time>
      </header>

      {post.imageUrl ? (
        <img src={post.imageUrl} alt={`${post.authorUsername} gönderisi: ${post.caption}`} onError={onImageError}
          className="aspect-square w-full bg-neutral-200 object-cover" />
      ) : (
        <div role="img" aria-label="Görsel yok" className="aspect-square w-full bg-neutral-200" />
      )}

      <div className="px-4 py-3">
        <div className="flex items-center gap-4">
          <button type="button" onClick={() => void toggleLike()} disabled={pending || likeBlocked} aria-pressed={post.likedByMe}
            aria-label={post.likedByMe ? 'Beğenmekten vazgeç' : 'Beğen'}
            title={likeBlocked ? 'Gönderi yayınlanınca beğenilebilir' : undefined}
            className={`${post.likedByMe ? 'text-red-600' : 'text-neutral-700'} disabled:opacity-40`}>
            <HeartIcon filled={post.likedByMe} />
          </button>
          <Link to={`/gonderi/${post.id}`} className="text-sm text-neutral-600 hover:underline">
            {post.commentCount} yorum
          </Link>
        </div>
        <p className="mt-2 text-sm font-semibold">{post.likeCount} beğeni</p>
        <p className="mt-1 text-sm">
          <span className="font-semibold">{post.authorUsername}</span> {post.caption}
        </p>
        {error && (
          <p role="alert" className="mt-2 text-sm text-red-600">
            {error}
          </p>
        )}
      </div>
    </article>
  )
}
