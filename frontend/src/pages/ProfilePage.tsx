import { useCallback, useEffect, useRef, useState } from 'react'
import { Camera, Lock, UserX } from 'lucide-react'
import { Link, useParams } from 'react-router'
import { api } from '../api/client'
import type { components } from '../api/schema'
import { LoadMore } from '../components/LoadMore'
import type { Post } from '../components/PostCard'
import { Avatar } from '../components/ui/Avatar'
import { buttonClass } from '../components/ui/button'
import { EmptyState, ErrorState, LoadingState } from '../components/ui/states'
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
      <EmptyState icon={UserX}>
        <p role="alert">Kullanıcı bulunamadı.</p>
        <Link to="/" className={`${buttonClass({ variant: 'secondary', size: 'sm' })} mt-4`}>Akışa dön</Link>
      </EmptyState>
    )
  }
  if (state === 'loading') return <LoadingState />
  if (state === 'error' || !profile) {
    return <ErrorState message="Profil yüklenemedi." onRetry={() => { setState('loading'); reload() }} />
  }

  return (
    <section className="py-4">
      <header className="flex items-start gap-4 px-1 sm:gap-8">
        <Avatar name={profile.username} id={profile.id} size="lg" />
        <div className="grid min-w-0 flex-1 gap-3 sm:grid-cols-[1fr_auto] sm:items-center">
          <div className="min-w-0">
            <h2 className="truncate text-xl font-bold">{profile.username}</h2>
            {profile.privateAccount && (
              <p className="flex items-center gap-1 text-sm text-muted">
                <Lock size={14} aria-hidden="true" />
                Gizli hesap
              </p>
            )}
          </div>
          <dl className="flex gap-6 sm:col-span-2 sm:row-start-2">
            <Stat label="gönderi" value={profile.postCount} />
            <Stat label="takipçi" value={profile.followerCount} to={`/profil/${profile.id}/takipciler`} />
            <Stat label="takip" value={profile.followingCount} to={`/profil/${profile.id}/takip-edilenler`} />
          </dl>
          <div className="sm:col-start-2 sm:row-start-1">
            {profile.relationship === 'SELF'
              ? <PrivacySwitch profile={profile} onChange={setProfile} />
              : <FollowButton profile={profile} onChanged={reload} />}
          </div>
        </div>
      </header>

      <div className="mt-6">
        {!profile.canViewPosts ? (
          <EmptyState icon={Lock}>Bu hesap gizli. Gönderileri görmek için takip isteği gönder.</EmptyState>
        ) : posts.length === 0 ? (
          <EmptyState icon={Camera}>Henüz gönderi yok.</EmptyState>
        ) : (
          <div className="overflow-hidden rounded-xl">
          <ul className="grid grid-cols-3 gap-1">
            {posts.map((post) => (
              <li key={post.id}>
                <Link to={`/gonderi/${post.id}`} aria-label={`Gönderi: ${post.caption}`} className="block transition hover:opacity-90">
                  {post.thumbnailUrl ? (
                    <img src={post.thumbnailUrl} alt="" onError={handleImageError}
                      className="aspect-square w-full bg-subtle object-cover" />
                  ) : (
                    <div className="aspect-square w-full bg-subtle" />
                  )}
                </Link>
              </li>
            ))}
          </ul>
          </div>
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
      <dt className="text-xs text-muted sm:text-sm">{label}</dt>
    </>
  )
  return to
    ? <div><Link to={to} className="flex flex-col items-center text-sm hover:underline sm:flex-row sm:gap-1">{content}</Link></div>
    : <div className="flex flex-col items-center text-sm sm:flex-row sm:gap-1">{content}</div>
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
    <div className="sm:text-right">
      <button type="button" onClick={() => void click()} disabled={pending}
        className={buttonClass({ variant: relationship === 'NONE' ? 'primary' : 'secondary', size: 'md' })}>
        {FOLLOW_ACTIONS[relationship]}
      </button>
      {relationship === 'REQUESTED' && <p className="mt-1 text-xs text-muted">İstek gönderildi</p>}
      {error && <p role="alert" className="mt-1 text-xs text-danger">{error}</p>}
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
    <div className="sm:text-right">
      <button type="button" role="switch" aria-checked={profile.privateAccount} onClick={() => void toggle()}
        disabled={pending}
        className="flex items-center gap-2 rounded-lg text-sm disabled:opacity-50 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-accent">
        <span>Gizli hesap</span>
        <span aria-hidden="true"
          className={`inline-block h-6 w-11 rounded-full p-0.5 transition ${profile.privateAccount ? 'bg-accent' : 'bg-line'}`}>
          <span className={`block size-5 rounded-full bg-accent-ink shadow transition ${profile.privateAccount ? 'translate-x-5' : ''}`} />
        </span>
      </button>
      {error && <p role="alert" className="mt-1 text-xs text-danger">{error}</p>}
    </div>
  )
}
