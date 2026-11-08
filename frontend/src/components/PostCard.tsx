import { useState } from 'react'
import { Heart, MessageCircle } from 'lucide-react'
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

// Soft hues that stay legible with white initials in both themes.
const AVATAR_HUES = [262, 330, 200, 160, 24, 350]

function avatarColor(userId: number | string) {
  const n = Number(userId)
  const hue = AVATAR_HUES[(Number.isFinite(n) ? Math.abs(n) : String(userId).length) % AVATAR_HUES.length]
  return `hsl(${hue} 55% 45%)`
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
    <article className="overflow-hidden rounded-2xl border border-line bg-surface shadow-sm">
      <header className="flex items-center gap-3 px-4 py-3">
        <Link to={`/profil/${post.userId}`} className="flex items-center gap-2.5 font-semibold hover:underline">
          <span aria-hidden="true" style={{ backgroundColor: avatarColor(post.userId) }}
            className="flex size-8 items-center justify-center rounded-full text-sm font-bold text-white">
            {post.authorUsername.charAt(0).toUpperCase()}
          </span>
          {post.authorUsername}
        </Link>
        <span aria-hidden="true" className="-mx-1.5 text-muted">·</span>
        <time dateTime={post.createdAt} className="text-xs text-muted">
          {formatRelativeTime(post.createdAt)}
        </time>
      </header>

      {post.imageUrl ? (
        <img src={post.imageUrl} alt={`${post.authorUsername} gönderisi: ${post.caption}`} onError={onImageError}
          className="aspect-square w-full bg-subtle object-cover" />
      ) : (
        <div role="img" aria-label="Görsel yok" className="aspect-square w-full bg-subtle" />
      )}

      <div className="px-4 py-3">
        <div className="flex items-center gap-4">
          <button type="button" onClick={() => void toggleLike()} disabled={pending || likeBlocked} aria-pressed={post.likedByMe}
            aria-label={post.likedByMe ? 'Beğenmekten vazgeç' : 'Beğen'}
            title={likeBlocked ? 'Gönderi yayınlanınca beğenilebilir' : undefined}
            className={`${post.likedByMe ? 'text-like' : 'text-muted hover:text-ink'} rounded-md transition active:scale-90 disabled:opacity-40 focus-visible:outline-2 focus-visible:outline-accent`}>
            <Heart size={24} aria-hidden="true"
              className={post.likedByMe ? 'fill-current motion-safe:animate-[like-pop_300ms]' : ''} />
          </button>
          <Link to={`/gonderi/${post.id}`}
            className="flex items-center gap-1.5 text-sm text-muted hover:text-ink">
            <MessageCircle size={22} aria-hidden="true" />
            {post.commentCount} yorum
          </Link>
        </div>
        <p className="mt-2 text-sm font-semibold">{post.likeCount} beğeni</p>
        <p className="mt-1 text-sm">
          <span className="font-semibold">{post.authorUsername}</span> {post.caption}
        </p>
        {error && (
          <p role="alert" className="mt-2 text-sm text-danger">
            {error}
          </p>
        )}
      </div>
    </article>
  )
}
