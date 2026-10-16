import { useCallback, useEffect, useState } from 'react'
import { Link, useNavigate } from 'react-router'
import { api } from '../api/client'
import type { components } from '../api/schema'
import { LoadMore } from '../components/LoadMore'
import { useInbox } from '../inbox/useInbox'
import { formatRelativeTime } from '../lib/relativeTime'
import { useDocumentTitle } from '../lib/useDocumentTitle'

type Notification = components['schemas']['NotificationResponse']
type FollowRequest = components['schemas']['FollowRequestResponse']

const LIMIT = 50

async function loadAll(): Promise<{ notifications: Notification[]; requests: FollowRequest[] }> {
  const [notifications, requests] = await Promise.all([
    api.GET('/api/notifications', { params: { query: { limit: LIMIT } } }),
    api.GET('/api/follow-requests'),
  ])
  if (!notifications.data || !requests.data) throw new Error('inbox request failed')
  return { notifications: notifications.data, requests: requests.data }
}

function describe(notification: Notification): { text: string; to: string } {
  const actor = notification.actorUsername ?? 'Biri'
  const post = notification.postId !== undefined ? `/gonderi/${notification.postId}` : '/'
  switch (notification.type) {
    case 'FOLLOW':
      return { text: `${actor} seni takip etmeye başladı.`, to: notification.actorUserId !== undefined ? `/profil/${notification.actorUserId}` : '/' }
    case 'FOLLOW_ACCEPTED':
      return { text: `${actor} takip isteğini kabul etti.`, to: notification.actorUserId !== undefined ? `/profil/${notification.actorUserId}` : '/' }
    case 'LIKE':
      return { text: `${actor} gönderini beğendi.`, to: post }
    case 'COMMENT':
      return { text: `${actor} gönderine yorum yaptı.`, to: post }
    case 'POST_RESTORED':
      return { text: 'Gönderin yeniden incelendi ve yayınlandı.', to: post }
    case 'POST_REJECTED':
      return { text: 'Gönderin topluluk kurallarına uymadığı için reddedildi.', to: post }
  }
}

export default function NotificationsPage() {
  useDocumentTitle('Bildirimler')
  const { refresh: refreshBadge } = useInbox()
  const [notifications, setNotifications] = useState<Notification[]>([])
  const [requests, setRequests] = useState<FollowRequest[]>([])
  const [status, setStatus] = useState<'loading' | 'error' | 'ready'>('loading')
  const [hasMore, setHasMore] = useState(false)
  const [more, setMore] = useState<'idle' | 'loading' | 'error'>('idle')
  const [reloadToken, setReloadToken] = useState(0)

  useEffect(() => {
    let cancelled = false
    void (async () => {
      try {
        const loaded = await loadAll()
        if (cancelled) return
        setNotifications(loaded.notifications)
        setRequests(loaded.requests)
        setHasMore(loaded.notifications.length >= LIMIT)
        setStatus('ready')
      } catch {
        if (!cancelled) setStatus('error')
      }
    })()
    return () => {
      cancelled = true
    }
  }, [reloadToken])

  const retry = useCallback(() => {
    setStatus('loading')
    setReloadToken((token) => token + 1)
  }, [])

  async function loadMore() {
    const last = notifications[notifications.length - 1]
    if (more === 'loading' || !last) return
    setMore('loading')
    try {
      const { data } = await api.GET('/api/notifications', { params: { query: { limit: LIMIT, before: last.id } } })
      if (!data) throw new Error('notifications request failed')
      setNotifications((current) => {
        const known = new Set(current.map((item) => item.id))
        return [...current, ...data.filter((item) => !known.has(item.id))]
      })
      setHasMore(data.length >= LIMIT)
      setMore('idle')
    } catch {
      setMore('error')
    }
  }

  const unread = notifications.filter((notification) => !notification.read).length
  const [error, setError] = useState<string | null>(null)

  async function markAllRead() {
    setError(null)
    const before = notifications
    setNotifications((current) => current.map((notification) => ({ ...notification, read: true })))
    try {
      const { response } = await api.POST('/api/notifications/read-all')
      if (!response.ok) throw new Error('read-all failed')
      refreshBadge()
    } catch {
      setNotifications(before)
      setError('Bildirimler okundu olarak işaretlenemedi. Lütfen tekrar dene.')
    }
  }

  if (status === 'loading') return <p className="p-6 text-neutral-500">Yükleniyor…</p>
  if (status === 'error') {
    return (
      <div className="p-6 text-center">
        <p role="alert" className="text-red-600">Bildirimler yüklenemedi.</p>
        <button type="button" onClick={retry} className="mt-3 rounded-md bg-neutral-900 px-3 py-2 text-sm font-medium text-white">
          Tekrar dene
        </button>
      </div>
    )
  }

  return (
    <section className="py-4">
      <h2 className="sr-only">Bildirimler</h2>

      {requests.length > 0 && (
        <section aria-label="Takip istekleri" className="mb-6">
          <h3 className="mb-2 text-sm font-semibold text-neutral-700">Takip istekleri</h3>
          <ul className="divide-y divide-neutral-200 rounded-lg border border-neutral-200 bg-white">
            {requests.map((request) => (
              <RequestRow key={request.id} request={request}
                onDone={() => {
                  setRequests((current) => current.filter((item) => item.id !== request.id))
                  refreshBadge()
                }} />
            ))}
          </ul>
        </section>
      )}

      <section aria-label="Bildirim listesi">
        <div className="mb-2 flex items-center justify-between">
          <h3 className="text-sm font-semibold text-neutral-700">Bildirimler</h3>
          {unread > 0 && (
            <button type="button" onClick={() => void markAllRead()} className="text-sm text-neutral-600 underline">
              Tümünü okundu say
            </button>
          )}
        </div>
        {error && <p role="alert" className="mb-2 text-sm text-red-600">{error}</p>}
        {notifications.length === 0 ? (
          <p className="p-6 text-center text-neutral-600">Henüz bildirimin yok.</p>
        ) : (
          <ul className="divide-y divide-neutral-200 rounded-lg border border-neutral-200 bg-white">
            {notifications.map((notification) => (
              <NotificationRow key={notification.id} notification={notification}
                onRead={() => {
                  setNotifications((current) => current.map((item) => (item.id === notification.id ? { ...item, read: true } : item)))
                  refreshBadge()
                }} />
            ))}
          </ul>
        )}
        {hasMore && <LoadMore onClick={() => void loadMore()} state={more} />}
      </section>
    </section>
  )
}

function NotificationRow({ notification, onRead }: { notification: Notification; onRead: () => void }) {
  const navigate = useNavigate()
  const { text, to } = describe(notification)

  // Opening a notification marks it read; if that fails the notification stays unread and
  // the user still gets where they were going.
  async function open(event: React.MouseEvent) {
    event.preventDefault()
    if (!notification.read) {
      try {
        const { response } = await api.POST('/api/notifications/{id}/read', { params: { path: { id: notification.id } } })
        if (response.ok) onRead()
      } catch {
        // navigate anyway
      }
    }
    void navigate(to)
  }

  return (
    <li>
      <Link to={to} onClick={(event) => void open(event)}
        className={`flex items-start gap-3 px-4 py-3 hover:bg-neutral-50 ${notification.read ? 'text-neutral-600' : 'font-medium text-neutral-900'}`}>
        <span aria-hidden="true" className={`mt-1.5 h-2 w-2 shrink-0 rounded-full ${notification.read ? 'bg-transparent' : 'bg-blue-600'}`} />
        <span className="flex-1 text-sm">
          {!notification.read && <><span className="sr-only">Okunmadı:</span>{' '}</>}
          {text}
        </span>
        <time dateTime={notification.createdAt} className="shrink-0 text-xs font-normal text-neutral-500">
          {formatRelativeTime(notification.createdAt)}
        </time>
      </Link>
    </li>
  )
}

function RequestRow({ request, onDone }: { request: FollowRequest; onDone: () => void }) {
  const [pending, setPending] = useState(false)
  const [error, setError] = useState<string | null>(null)

  async function answer(action: 'approve' | 'reject') {
    if (pending) return
    setPending(true)
    setError(null)
    try {
      const path = { params: { path: { id: request.id } } }
      const { response } = action === 'approve'
        ? await api.POST('/api/follow-requests/{id}/approve', path)
        : await api.POST('/api/follow-requests/{id}/reject', path)
      // 404: the request is gone already (withdrawn or answered elsewhere); nothing left to answer.
      if (response.ok || response.status === 404) onDone()
      else setError('İşlem tamamlanamadı. Lütfen tekrar dene.')
    } catch {
      setError('İşlem tamamlanamadı. Lütfen tekrar dene.')
    } finally {
      setPending(false)
    }
  }

  return (
    <li className="px-4 py-3">
      <div className="flex items-center justify-between gap-3">
        <div className="text-sm">
          <Link to={`/profil/${request.followerId}`} className="font-semibold hover:underline">{request.followerUsername}</Link>{' '}
          seni takip etmek istiyor.
          <time dateTime={request.createdAt} className="ml-2 text-xs text-neutral-500">{formatRelativeTime(request.createdAt)}</time>
        </div>
        <div className="flex shrink-0 gap-2">
          <button type="button" disabled={pending} onClick={() => void answer('approve')}
            aria-label={`${request.followerUsername} isteğini onayla`}
            className="rounded-md bg-neutral-900 px-3 py-1.5 text-sm font-medium text-white disabled:opacity-50">
            Onayla
          </button>
          <button type="button" disabled={pending} onClick={() => void answer('reject')}
            aria-label={`${request.followerUsername} isteğini reddet`}
            className="rounded-md border border-neutral-300 px-3 py-1.5 text-sm font-medium disabled:opacity-50">
            Reddet
          </button>
        </div>
      </div>
      {error && <p role="alert" className="mt-1 text-xs text-red-600">{error}</p>}
    </li>
  )
}
