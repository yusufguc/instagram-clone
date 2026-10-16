import type { ReactNode } from 'react'
import { Link } from 'react-router'
import { formatRelativeTime } from '../lib/relativeTime'
import type { Post } from './PostCard'

// What an admin needs to judge a post: who, when, the whole picture and the caption; the actions come in as children.
export function ModerationPostFrame({ post, onImageError, children }: {
  post: Post
  onImageError: () => void
  children: ReactNode
}) {
  return (
    <li className="overflow-hidden rounded-lg border border-neutral-200 bg-white">
      <div className="flex items-baseline justify-between px-4 py-3">
        <Link to={`/profil/${post.userId}`} className="font-semibold hover:underline">{post.authorUsername}</Link>
        <time dateTime={post.createdAt} className="text-xs text-neutral-500">
          Yüklendi: {formatRelativeTime(post.createdAt)}
        </time>
      </div>

      {post.imageUrl ? (
        <img src={post.imageUrl} alt={`İncelenen gönderi: ${post.caption}`} onError={onImageError}
          className="aspect-square w-full bg-neutral-200 object-contain" />
      ) : (
        <div role="img" aria-label="Görsel yok" className="aspect-square w-full bg-neutral-200" />
      )}

      <div className="px-4 py-3">
        <p className="text-sm">{post.caption}</p>
        {children}
      </div>
    </li>
  )
}
