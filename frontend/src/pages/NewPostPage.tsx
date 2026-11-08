import { useEffect, useRef, useState, type FormEvent } from 'react'
import { Link } from 'react-router'
import { api } from '../api/client'
import type { Post } from '../components/PostCard'
import { toApiError } from '../api/errors'
import { useDocumentTitle } from '../lib/useDocumentTitle'

const MAX_CAPTION_LENGTH = 2200
const MAX_FILE_BYTES = 10 * 1024 * 1024
const POLL_INTERVAL_MS = 2000
const POLL_ATTEMPTS = 30

const STATUS_TEXT: Record<Post['status'], string> = {
  PENDING: 'Gönderin inceleniyor…',
  PUBLISHED: 'Gönderin yayınlandı.',
  FLAGGED: 'Gönderin bir moderatör tarafından incelenecek. Onaylanana kadar yalnızca sen görebilirsin.',
  REJECTED: 'Gönderin topluluk kurallarına uymadığı için reddedildi.',
}

export default function NewPostPage() {
  useDocumentTitle('Yeni gönderi')
  const [file, setFile] = useState<File | null>(null)
  const [caption, setCaption] = useState('')
  const [error, setError] = useState<string | null>(null)
  const [sending, setSending] = useState(false)
  const [created, setCreated] = useState<Post | null>(null)
  const [gaveUp, setGaveUp] = useState(false)

  // The preview URL is made in the event handler that picks the file and freed
  // when the file changes or the page goes away.
  const [previewUrl, setPreviewUrl] = useState<string | null>(null)
  const previewRef = useRef<string | null>(null)
  useEffect(() => () => {
    if (previewRef.current) URL.revokeObjectURL(previewRef.current)
  }, [])

  function setPreview(next: File | null) {
    if (previewRef.current) URL.revokeObjectURL(previewRef.current)
    previewRef.current = next ? URL.createObjectURL(next) : null
    setPreviewUrl(previewRef.current)
  }

  // Moderation is asynchronous: the post starts PENDING and the verdict arrives
  // later, so ask again until it is no longer PENDING.
  const createdId = created?.id
  const pending = created?.status === 'PENDING'
  useEffect(() => {
    if (createdId === undefined || !pending) return
    let cancelled = false
    let timer: ReturnType<typeof setTimeout>
    let attempts = 0
    const poll = async () => {
      attempts += 1
      try {
        const { data } = await api.GET('/api/posts/{id}', { params: { path: { id: createdId } } })
        if (cancelled) return
        if (data && data.status !== 'PENDING') {
          setCreated(data)
          return
        }
      } catch {
        // try again on the next tick
      }
      if (cancelled) return
      if (attempts >= POLL_ATTEMPTS) setGaveUp(true)
      else timer = setTimeout(() => void poll(), POLL_INTERVAL_MS)
    }
    timer = setTimeout(() => void poll(), POLL_INTERVAL_MS)
    return () => {
      cancelled = true
      clearTimeout(timer)
    }
  }, [createdId, pending])

  function chooseFile(next: File | null) {
    setError(null)
    if (next && !next.type.startsWith('image/')) {
      setFile(null)
      setPreview(null)
      setError('Lütfen bir görsel dosyası seç.')
      return
    }
    if (next && next.size > MAX_FILE_BYTES) {
      setFile(null)
      setPreview(null)
      setError('Dosya çok büyük. En fazla 10 MB yükleyebilirsin.')
      return
    }
    setFile(next)
    setPreview(next)
  }

  async function submit(event: FormEvent) {
    event.preventDefault()
    const text = caption.trim()
    if (!file || !text || sending) return
    setSending(true)
    setError(null)
    try {
      const { data, response } = await api.POST('/api/posts', {
        body: { caption: text, image: '' },
        bodySerializer: () => {
          const form = new FormData()
          form.append('caption', text)
          form.append('image', file)
          return form
        },
      })
      if (data) {
        setGaveUp(false)
        setCreated(data)
      } else {
        setError(toApiError(response.status, await response.clone().json().catch(() => undefined)).message)
      }
    } catch {
      setError('Gönderi yüklenemedi. Bağlantını kontrol edip tekrar dene.')
    } finally {
      setSending(false)
    }
  }

  function reset() {
    setCreated(null)
    setFile(null)
    setPreview(null)
    setCaption('')
    setGaveUp(false)
  }

  if (created) {
    return (
      <section className="py-6 text-center">
        <h2 className="text-lg font-semibold">Yeni gönderi</h2>
        <p role="status" className="mt-3 text-muted">
          {gaveUp ? 'İnceleme beklenenden uzun sürüyor. Sonucu daha sonra gönderi sayfasından görebilirsin.' : STATUS_TEXT[created.status]}
        </p>
        <div className="mt-4 flex justify-center gap-4 text-sm">
          <Link to={`/gonderi/${created.id}`} className="underline">Gönderiyi aç</Link>
          <button type="button" onClick={reset} className="underline">Bir tane daha yükle</button>
        </div>
      </section>
    )
  }

  return (
    <section className="py-4">
      <h2 className="text-lg font-semibold">Yeni gönderi</h2>
      <form onSubmit={(event) => void submit(event)} className="mt-4 space-y-4">
        <div>
          <label htmlFor="image" className="block text-sm font-medium">Fotoğraf</label>
          <input id="image" type="file" accept="image/*" onChange={(event) => chooseFile(event.target.files?.[0] ?? null)}
            className="mt-1 block w-full text-sm" />
          {previewUrl && <img src={previewUrl} alt="Seçilen fotoğrafın önizlemesi" className="mt-3 max-h-80 w-full rounded-md object-contain" />}
        </div>
        <div>
          <label htmlFor="caption" className="block text-sm font-medium">Açıklama</label>
          <textarea id="caption" value={caption} onChange={(event) => setCaption(event.target.value)}
            maxLength={MAX_CAPTION_LENGTH} rows={3}
            className="mt-1 w-full rounded-md border border-line bg-surface px-3 py-2 text-sm focus:border-accent focus:outline-none" />
        </div>
        {error && <p role="alert" className="text-sm text-danger">{error}</p>}
        <button type="submit" disabled={sending || !file || caption.trim() === ''}
          className="rounded-lg bg-accent hover:opacity-90 px-4 py-2 text-sm font-semibold text-accent-ink disabled:opacity-50">
          {sending ? 'Yükleniyor…' : 'Paylaş'}
        </button>
      </form>
    </section>
  )
}
