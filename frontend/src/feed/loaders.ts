import { api } from '../api/client'
import type { Post } from '../components/PostCard'

const LIMIT = 20

export async function loadFeed(): Promise<Post[]> {
  const { data } = await api.GET('/api/feed', { params: { query: { limit: LIMIT } } })
  if (!data) throw new Error('feed request failed')
  return data
}

export async function loadDiscover(): Promise<Post[]> {
  const { data } = await api.GET('/api/discover', { params: { query: { limit: LIMIT } } })
  if (!data) throw new Error('discover request failed')
  return data
}
