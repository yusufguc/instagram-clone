import { useCallback, useEffect, useRef, useState } from 'react'
import { Link, useParams } from 'react-router'
import { api } from '../api/client'
import type { components } from '../api/schema'
import { LoadMore } from '../components/LoadMore'
import type { Post } from '../components/PostCard'
import { useDocumentTitle } from '../lib/useDocumentTitle'

type Profile = components['schemas']['ProfileResponse']

const POSTS_LIMIT = 30
// The API never returns more than this in one answer.
const MAX_LOADED = 100
// Same reason as the lists: image links are signed and expire, so a broken
// thumbnail refetches the page, but not more often than this.
const IMAGE_REFRESH_MIN_INTERVAL_MS = 30_000

type Loaded = { profile: Profile; posts: Post[] }

async function loadProfile(id: number, limit: number): Promise<Loaded | 'not-found'> {
  const [profileResult, postsResult] = await Promise.all([
    api.GET('/api/users/{id}', { params: { path: { id } } }),
    api.GET('/api/users/{id}/posts', { params: { path: { id }, query: { limit } } }),
  ])
  if (profileResult.response.status === 404 || postsResult.response.status === 404) return 'not-found'
  if (!profileResult.data || !postsResult.data) throw new Error('profile request failed')
  return { profile: profileResult.data, posts: postsResult.data }
}

export default function ProfilePage() {
  const id = Number(useParams().id)
  const validId = Number.isSafeInteger(id) && id > 0
  const [state, setState] = useState<'loading' | 'error' | 'not-found' | 'ready'>('loading')
  const [profile, setProfile] = useState<Profile | null>(null)
  useDocumentTitle(profile?.username ?? 'Profil')
  const [posts, setPosts] = useState<Post[]>([])
  const [reloadToken, setReloadToken] = useState(0)
  const loadedFor = useRef<number | null>(null)
  const shownPosts = useRef<Post[]>([])
  const [hasMore, setHasMore] = useState(false)
  const [more, setMore] = useState<'idle' | 'loading' | 'error'>('idle')
  const lastImageRefresh = useRef(0)

  // The first load and later refetches share this effect. A refetch that fails
  // keeps what is already on screen; only a first load shows the error.
  useEffect(() => {
    if (!validId) return
    let cancelled = false
    // A refetch asks for as many posts as are shown, so it does not throw away the pages already opened.
    const limit = loadedFor.current === id ? Math.min(Math.max(POSTS_LIMIT, shownPosts.current.length), MAX_LOADED) : POSTS_LIMIT
    void (async () => {
      try {
        const result = await loadProfile(id, limit)
        if (cancelled) return
        if (result === 'not-found') {
          setState('not-found')
          return
        }
        loadedFor.current = id
        setProfile(result.profile)
        shownPosts.current = result.posts
        setPosts(result.posts)
        setHasMore(result.posts.length >= limit)
        setMore('idle')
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

  async function loadMore() {
    const last = shownPosts.current[shownPosts.current.length - 1]
    if (more === 'loading' || !last) return
    setMore('loading')
    try {
      const { data } = await api.GET('/api/users/{id}/posts', {
        params: { path: { id }, query: { limit: POSTS_LIMIT, before: last.id } },
      })
      if (!data) throw new Error('posts request failed')
      const known = new Set(shownPosts.current.map((post) => post.id))
      const merged = [...shownPosts.current, ...data.filter((post) => !known.has(post.id))]
      shownPosts.current = merged
      setPosts(merged)
      setHasMore(data.length >= POSTS_LIMIT)
      setMore('idle')
    } catch {
      setMore('error')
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
      <div className="p-6 text-center">
        <p role="alert" className="text-neutral-700">Kullanıcı bulunamadı.</p>
        <Link to="/" className="mt-3 inline-block text-sm underline">Akışa dön</Link>
      </div>
    )
  }
  if (state === 'loading') return <p className="p-6 text-neutral-500">Yükleniyor…</p>
  if (state === 'error' || !profile) {
    return (
      <div className="p-6 text-center">
        <p role="alert" className="text-red-600">Profil yüklenemedi.</p>
        <button type="button" onClick={() => { setState('loading'); reload() }}
          className="mt-3 rounded-md bg-neutral-900 px-3 py-2 text-sm font-medium text-white">
          Tekrar dene
        </button>
      </div>
    )
  }

  return (
    <section className="py-4">
      <header className="flex items-start justify-between gap-4 px-1">
        <div>
          <h2 className="text-xl font-semibold">{profile.username}</h2>
          {profile.privateAccount && <p className="text-sm text-neutral-500">Gizli hesap</p>}
        </div>
        {profile.relationship === 'SELF'
          ? <PrivacySwitch profile={profile} onChange={setProfile} />
          : <FollowButton profile={profile} onChanged={reload} />}
      </header>

      <dl className="mt-4 flex gap-6 px-1 text-sm">
        <Stat label="gönderi" value={profile.postCount} />
        <Stat label="takipçi" value={profile.followerCount} to={`/profil/${profile.id}/takipciler`} />
        <Stat label="takip" value={profile.followingCount} to={`/profil/${profile.id}/takip-edilenler`} />
      </dl>

      <div className="mt-6">
        {!profile.canViewPosts ? (
          <p className="rounded-lg border border-neutral-200 bg-white p-6 text-center text-neutral-600">
            Bu hesap gizli. Gönderileri görmek için takip isteği gönder.
          </p>
        ) : posts.length === 0 ? (
          <p className="p-6 text-center text-neutral-600">Henüz gönderi yok.</p>
        ) : (
          <ul className="grid grid-cols-3 gap-1">
            {posts.map((post) => (
              <li key={post.id}>
                <Link to={`/gonderi/${post.id}`} aria-label={`Gönderi: ${post.caption}`}>
                  {post.thumbnailUrl ? (
                    <img src={post.thumbnailUrl} alt="" onError={handleImageError}
                      className="aspect-square w-full bg-neutral-200 object-cover" />
                  ) : (
                    <div className="aspect-square w-full bg-neutral-200" />
                  )}
                </Link>
              </li>
            ))}
          </ul>
        )}
        {hasMore && <LoadMore onClick={() => void loadMore()} state={more} />}
      </div>
    </section>
  )
}

function Stat({ label, value, to }: { label: string; value: number; to?: string }) {
  const content = (
    <>
      <dd className="font-semibold">{value}</dd>
      <dt className="text-neutral-600">{label}</dt>
    </>
  )
  return to
    ? <div><Link to={to} className="flex gap-1 hover:underline">{content}</Link></div>
    : <div className="flex gap-1">{content}</div>
}

const FOLLOW_ACTIONS = {
  NONE: 'Takip et',
  REQUESTED: 'İsteği geri çek',
  FOLLOWING: 'Takipten çık',
} as const

function FollowButton({ profile, onChanged }: { profile: Profile; onChanged: () => void }) {
  const [pending, setPending] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const relationship = profile.relationship === 'SELF' ? 'NONE' : profile.relationship

  async function click() {
    if (pending) return
    setPending(true)
    setError(null)
    try {
      const path = { params: { path: { id: profile.id } } }
      const { response } = relationship === 'NONE'
        ? await api.POST('/api/users/{id}/follow', path)
        : await api.DELETE('/api/users/{id}/follow', path)
      // 409 (already following) and 404 (nothing to undo) mean the screen was
      // out of date; refetching shows the truth either way.
      if (response.ok || response.status === 409 || response.status === 404) onChanged()
      else setError('İşlem tamamlanamadı. Lütfen tekrar dene.')
    } catch {
      setError('İşlem tamamlanamadı. Lütfen tekrar dene.')
    } finally {
      setPending(false)
    }
  }

  return (
    <div className="text-right">
      <button type="button" onClick={() => void click()} disabled={pending}
        className={relationship === 'NONE'
          ? 'rounded-md bg-neutral-900 px-4 py-2 text-sm font-medium text-white disabled:opacity-50'
          : 'rounded-md border border-neutral-300 px-4 py-2 text-sm font-medium disabled:opacity-50'}>
        {FOLLOW_ACTIONS[relationship]}
      </button>
      {relationship === 'REQUESTED' && <p className="mt-1 text-xs text-neutral-500">İstek gönderildi</p>}
      {error && <p role="alert" className="mt-1 text-xs text-red-600">{error}</p>}
    </div>
  )
}

function PrivacySwitch({ profile, onChange }: { profile: Profile; onChange: (profile: Profile) => void }) {
  const [pending, setPending] = useState(false)
  const [error, setError] = useState<string | null>(null)

  async function toggle() {
    if (pending) return
    setPending(true)
    setError(null)
    try {
      const { data } = await api.PATCH('/api/users/me/privacy', { body: { privateAccount: !profile.privateAccount } })
      if (data) onChange({ ...profile, privateAccount: data.privateAccount })
      else setError('Ayar kaydedilemedi. Lütfen tekrar dene.')
    } catch {
      setError('Ayar kaydedilemedi. Lütfen tekrar dene.')
    } finally {
      setPending(false)
    }
  }

  return (
    <div className="text-right">
      <button type="button" role="switch" aria-checked={profile.privateAccount} onClick={() => void toggle()}
        disabled={pending} className="flex items-center gap-2 text-sm disabled:opacity-50">
        <span>Gizli hesap</span>
        <span aria-hidden="true"
          className={`inline-block h-5 w-9 rounded-full p-0.5 transition ${profile.privateAccount ? 'bg-neutral-900' : 'bg-neutral-300'}`}>
          <span className={`block h-4 w-4 rounded-full bg-white transition ${profile.privateAccount ? 'translate-x-4' : ''}`} />
        </span>
      </button>
      {error && <p role="alert" className="mt-1 text-xs text-red-600">{error}</p>}
    </div>
  )
}
