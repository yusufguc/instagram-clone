import { useEffect, useRef, useState, type FormEvent } from 'react'
import { CircleCheck, CircleX, ImagePlus, LoaderCircle, ShieldAlert } from 'lucide-react'
import { Link } from 'react-router'
import { api } from '../api/client'
import type { Post } from '../components/PostCard'
import { toApiError } from '../api/errors'
import { buttonClass } from '../components/ui/button'
import { useDocumentTitle } from '../lib/useDocumentTitle'

const MAX_CAPTION_LENGTH = 2200
const MAX_FILE_BYTES = 10 * 1024 * 1024
const POLL_INTERVAL_MS = 2000
const POLL_ATTEMPTS = 30

const UNAVAILABLE_TEXT = 'Fotoğraf servisi şu an yanıt vermiyor. Biraz sonra tekrar dene.'

// openapi-fetch has already read the body of an error answer and hands it over as `error` (the document does not declare it).
function failureMessage(response: Response, error: unknown): string {
  if (response.status === 503) return UNAVAILABLE_TEXT
  return toApiError(response.status, error).message
}

const STATUS_TEXT: Record<Post['status'], string> = {
  PENDING: 'Gönderin inceleniyor…',
  PUBLISHED: 'Gönderin yayınlandı.',
  FLAGGED: 'Gönderin bir moderatör tarafından incelenecek. Onaylanana kadar yalnızca sen görebilirsin.',
  REJECTED: 'Gönderin topluluk kurallarına uymadığı için reddedildi.',
}

const STATUS_ICON: Record<Post['status'], { Icon: typeof CircleCheck; tone: string }> = {
  PENDING: { Icon: LoaderCircle, tone: 'text-muted' },
  PUBLISHED: { Icon: CircleCheck, tone: 'text-accent' },
  FLAGGED: { Icon: ShieldAlert, tone: 'text-accent' },
  REJECTED: { Icon: CircleX, tone: 'text-danger' },
}

export default function NewPostPage() {
  useDocumentTitle('Yeni gönderi')
  const [file, setFile] = useState<File | null>(null)
  const [caption, setCaption] = useState('')
  const [error, setError] = useState<string | null>(null)
  const [sending, setSending] = useState(false)
  const [created, setCreated] = useState<Post | null>(null)
  const [gaveUp, setGaveUp] = useState(false)

  // Two steps (ADR-0014): the photo goes to the media service and comes back as a key, then the post is created from the
  // key. When the second step fails because the service is out of reach, the photo is already uploaded: the next try
  // sends the same key instead of uploading the photo again.
  const uploadedRef = useRef<{ file: File; mediaKey: string } | null>(null)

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
    uploadedRef.current = null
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
      let mediaKey = uploadedRef.current?.file === file ? uploadedRef.current.mediaKey : undefined
      if (!mediaKey) {
        const { data: uploaded, error: uploadError, response } = await api.POST('/api/media', {
          body: { image: '' },
          bodySerializer: () => {
            const form = new FormData()
            form.append('image', file)
            return form
          },
        })
        if (!uploaded) {
          setError(failureMessage(response, uploadError))
          return
        }
        mediaKey = uploaded.mediaKey
        uploadedRef.current = { file, mediaKey }
      }
      const { data, error: createError, response } = await api.POST('/api/posts', { body: { mediaKey, caption: text } })
      if (data) {
        uploadedRef.current = null
        setGaveUp(false)
        setCreated(data)
      } else {
        // Only "try again" keeps the uploaded photo; any other answer means the key will not work.
        if (response.status !== 503) uploadedRef.current = null
        setError(failureMessage(response, createError))
      }
    } catch {
      setError('Gönderi yüklenemedi. Bağlantını kontrol edip tekrar dene.')
    } finally {
      setSending(false)
    }
  }

  function reset() {
    uploadedRef.current = null
    setCreated(null)
    setFile(null)
    setPreview(null)
    setCaption('')
    setGaveUp(false)
  }

  if (created) {
    const { Icon, tone } = STATUS_ICON[created.status]
    return (
      <section className="py-4">
        <div className="flex flex-col items-center rounded-2xl border border-line bg-surface p-8 text-center shadow-sm">
          <h2 className="text-xl font-bold">Yeni gönderi</h2>
          {/* The picked file is still in hand (reset frees it), so no round trip is needed to show what was posted. */}
          {previewUrl && (
            <img src={previewUrl} alt="Paylaşılan fotoğraf" className="mt-4 size-28 rounded-xl object-cover" />
          )}
          <span aria-hidden="true" className={`mt-5 flex size-12 items-center justify-center rounded-full bg-subtle ${tone}`}>
            <Icon size={24} className={created.status === 'PENDING' && !gaveUp ? 'motion-safe:animate-spin' : ''} />
          </span>
          <p role="status" className="mt-3 text-muted">
            {gaveUp ? 'İnceleme beklenenden uzun sürüyor. Sonucu daha sonra gönderi sayfasından görebilirsin.' : STATUS_TEXT[created.status]}
          </p>
          <div className="mt-5 flex flex-wrap justify-center gap-3">
            <Link to={`/gonderi/${created.id}`} className={buttonClass({ variant: 'primary', size: 'md' })}>Gönderiyi aç</Link>
            <button type="button" onClick={reset} className={buttonClass({ variant: 'secondary', size: 'md' })}>Bir tane daha yükle</button>
          </div>
        </div>
      </section>
    )
  }

  return (
    <section className="py-4">
      <div className="rounded-2xl border border-line bg-surface p-5 shadow-sm">
      <h2 className="text-xl font-bold">Yeni gönderi</h2>
      <form onSubmit={(event) => void submit(event)} className="mt-4 space-y-4">
        <div>
          {/* The label stretches over the whole box so a click anywhere opens the picker; the helper text stays outside it to keep the label's name short. */}
          <div className="relative flex flex-col items-center gap-1 rounded-2xl border-2 border-dashed border-line bg-canvas px-4 py-8 text-center transition hover:border-accent has-[:focus-visible]:outline-2 has-[:focus-visible]:outline-offset-2 has-[:focus-visible]:outline-accent">
            <ImagePlus size={32} aria-hidden="true" className="text-muted" />
            <label htmlFor="image" className="cursor-pointer text-sm font-medium after:absolute after:inset-0">Fotoğraf</label>
            <p className="text-xs text-muted">Bir görsel seç (en fazla 10 MB)</p>
            <input id="image" type="file" accept="image/*" onChange={(event) => chooseFile(event.target.files?.[0] ?? null)}
              className="sr-only" />
          </div>
          {previewUrl && (
            <div className="mt-3 overflow-hidden rounded-xl bg-subtle">
              <img src={previewUrl} alt="Seçilen fotoğrafın önizlemesi" className="max-h-80 w-full object-contain" />
            </div>
          )}
        </div>
        <div>
          <label htmlFor="caption" className="block text-sm font-medium">Açıklama</label>
          <textarea id="caption" value={caption} onChange={(event) => setCaption(event.target.value)}
            maxLength={MAX_CAPTION_LENGTH} rows={3}
            className="mt-1.5 w-full rounded-xl border border-line bg-canvas p-3 text-sm placeholder:text-muted focus:border-accent focus:ring-2 focus:ring-accent/25 focus:outline-none" />
        </div>
        {error && <p role="alert" className="text-sm text-danger">{error}</p>}
        <button type="submit" disabled={sending || !file || caption.trim() === ''}
          className={`${buttonClass({ variant: 'primary', size: 'md' })} w-full`}>
          {sending ? 'Yükleniyor…' : 'Paylaş'}
        </button>
      </form>
      </div>
    </section>
  )
}
