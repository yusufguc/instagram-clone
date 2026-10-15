import { api } from '../api/client'
import type { Post } from '../components/PostCard'

/** What a list asks for: this many items, older than `before` (an id) if given. */
export type Page = { limit: number; before?: number }

export async function loadFeed({ limit, before }: Page): Promise<Post[]> {
  const { data } = await api.GET('/api/feed', { params: { query: { limit, before } } })
  if (!data) throw new Error('feed request failed')
  return data
}

// Trending is ranked, not chronological, so there is no cursor: asking for more means asking for a
// longer list from the top.
export async function loadDiscover({ limit }: Page): Promise<Post[]> {
  const { data } = await api.GET('/api/discover', { params: { query: { limit } } })
  if (!data) throw new Error('discover request failed')
  return data
}
