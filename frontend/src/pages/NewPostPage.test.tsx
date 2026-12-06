import { act, fireEvent, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { json, mockApi, postFixture } from '../test/mockApi'
import NewPostPage from './NewPostPage'

beforeEach(() => {
  URL.createObjectURL = vi.fn(() => 'blob:preview')
  URL.revokeObjectURL = vi.fn()
})
afterEach(() => {
  vi.useRealTimers()
  vi.unstubAllGlobals()
})

const png = (name = 'photo.png', size?: number) => {
  const file = new File(['x'], name, { type: 'image/png' })
  if (size !== undefined) Object.defineProperty(file, 'size', { value: size })
  return file
}

// What media-service answers to the first step.
const uploadedFixture = (mediaKey = 'posts/abc.png') => json(201, { mediaKey, thumbnailKey: 'posts/thumbnails/abc.jpg' })

function renderPage() {
  return render(
    <MemoryRouter>
      <NewPostPage />
    </MemoryRouter>,
  )
}

async function fill(file: File | null = png(), caption = 'gün batımı') {
  if (file) await userEvent.upload(screen.getByLabelText('Fotoğraf'), file)
  if (caption) await userEvent.type(screen.getByLabelText('Açıklama'), caption)
}

describe('NewPostPage', () => {
  it('only allows sharing once there is a photo and a caption', async () => {
    renderPage()
    const share = screen.getByRole('button', { name: 'Paylaş' })
    expect(share).toBeDisabled()
    await fill(png(), '')
    expect(share).toBeDisabled()
    await userEvent.type(screen.getByLabelText('Açıklama'), 'x')
    expect(share).toBeEnabled()
  })

  it('previews the chosen photo', async () => {
    renderPage()
    await fill()
    expect(screen.getByAltText('Seçilen fotoğrafın önizlemesi')).toHaveAttribute('src', 'blob:preview')
  })

  it('refuses a file that is too big, before any request', async () => {
    const api = mockApi({})
    renderPage()
    await fill(png('huge.png', 10 * 1024 * 1024 + 1))
    expect(await screen.findByRole('alert')).toHaveTextContent('Dosya çok büyük')
    expect(screen.getByRole('button', { name: 'Paylaş' })).toBeDisabled()
    expect(api.calls).toHaveLength(0)
  })

  it('refuses a file that is not an image', async () => {
    renderPage()
    const input = screen.getByLabelText('Fotoğraf')
    fireEvent.change(input, { target: { files: [new File(['x'], 'notes.txt', { type: 'text/plain' })] } })
    expect(await screen.findByRole('alert')).toHaveTextContent('görsel dosyası')
  })

  it('uploads the photo as multipart to the media service, then creates the post from the key it returned', async () => {
    // jsdom's File cannot be read back out of a Request, so the fields are
    // observed as they are put into the form; the real wire format is covered by
    // the browser run against the real backend.
    const append = vi.spyOn(FormData.prototype, 'append')
    const api = mockApi({
      'POST /api/media': () => uploadedFixture('posts/abc.png'),
      'POST /api/posts': () => json(201, postFixture({ id: 7, status: 'PUBLISHED' })),
    })
    renderPage()
    await fill()
    await userEvent.click(screen.getByRole('button', { name: 'Paylaş' }))

    expect(await screen.findByText('Gönderin yayınlandı.')).toBeInTheDocument()
    expect(api.to('POST /api/media')[0].request.headers.get('content-type')).toMatch(/^multipart\/form-data; boundary=/)
    const image = append.mock.calls.find(([name]) => name === 'image')?.[1] as File
    expect(image.name).toBe('photo.png')
    expect(append).not.toHaveBeenCalledWith('caption', expect.anything())
    const create = api.to('POST /api/posts')[0].request
    expect(create.headers.get('content-type')).toMatch(/^application\/json/)
    expect(await create.json()).toEqual({ mediaKey: 'posts/abc.png', caption: 'gün batımı' })
    expect(api.calls.map((call) => call.key)).toEqual(['POST /api/media', 'POST /api/posts'])
    expect(screen.getByRole('link', { name: 'Gönderiyi aç' })).toHaveAttribute('href', '/gonderi/7')
    append.mockRestore()
  })

  it('sends the caption without surrounding spaces', async () => {
    const api = mockApi({
      'POST /api/media': () => uploadedFixture(),
      'POST /api/posts': () => json(201, postFixture({ id: 7, status: 'PUBLISHED' })),
    })
    renderPage()
    await fill(png(), '  gün batımı  ')
    await userEvent.click(screen.getByRole('button', { name: 'Paylaş' }))
    await screen.findByText('Gönderin yayınlandı.')
    expect(await api.to('POST /api/posts')[0].request.json()).toMatchObject({ caption: 'gün batımı' })
  })

  it('stops asking about the verdict once the page is left', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    const api = mockApi({
      'POST /api/media': () => uploadedFixture(),
      'POST /api/posts': () => json(201, postFixture({ id: 7, status: 'PENDING' })),
      'GET /api/posts/7': () => json(200, postFixture({ id: 7, status: 'PENDING' })),
    })
    const { unmount } = renderPage()
    await fill()
    await userEvent.click(screen.getByRole('button', { name: 'Paylaş' }))
    await screen.findByRole('status')
    unmount()
    await act(() => vi.advanceTimersByTimeAsync(10_000))
    expect(api.count('GET /api/posts/7')).toBe(0)
  })

  it.each([
    ['FLAGGED', 'bir moderatör tarafından incelenecek'],
    ['REJECTED', 'reddedildi'],
  ])('tells the user when moderation ends %s', async (status, text) => {
    mockApi({ 'POST /api/media': () => uploadedFixture(), 'POST /api/posts': () => json(201, postFixture({ id: 7, status })) })
    renderPage()
    await fill()
    await userEvent.click(screen.getByRole('button', { name: 'Paylaş' }))
    expect(await screen.findByRole('status')).toHaveTextContent(text)
  })

  it('waits on PENDING and shows the verdict when it arrives', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    let verdict = 'PENDING'
    const api = mockApi({
      'POST /api/media': () => uploadedFixture(),
      'POST /api/posts': () => json(201, postFixture({ id: 7, status: 'PENDING' })),
      'GET /api/posts/7': () => json(200, postFixture({ id: 7, status: verdict })),
    })
    renderPage()
    await fill()
    await userEvent.click(screen.getByRole('button', { name: 'Paylaş' }))
    expect(await screen.findByRole('status')).toHaveTextContent('inceleniyor')

    await act(() => vi.advanceTimersByTimeAsync(2000))
    expect(api.count('GET /api/posts/7')).toBe(1)
    expect(screen.getByRole('status')).toHaveTextContent('inceleniyor')

    verdict = 'PUBLISHED'
    await act(() => vi.advanceTimersByTimeAsync(2000))
    expect(screen.getByRole('status')).toHaveTextContent('Gönderin yayınlandı.')
    const polls = api.count('GET /api/posts/7')
    await act(() => vi.advanceTimersByTimeAsync(10_000))
    expect(api.count('GET /api/posts/7')).toBe(polls)
  })

  it('shows a rejection that arrives while waiting', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    mockApi({
      'POST /api/media': () => uploadedFixture(),
      'POST /api/posts': () => json(201, postFixture({ id: 7, status: 'PENDING' })),
      'GET /api/posts/7': () => json(200, postFixture({ id: 7, status: 'REJECTED' })),
    })
    renderPage()
    await fill()
    await userEvent.click(screen.getByRole('button', { name: 'Paylaş' }))
    await screen.findByRole('status')
    await act(() => vi.advanceTimersByTimeAsync(2000))
    expect(screen.getByRole('status')).toHaveTextContent('reddedildi')
  })

  it('stops waiting after a while and says the review is slow', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    const api = mockApi({
      'POST /api/media': () => uploadedFixture(),
      'POST /api/posts': () => json(201, postFixture({ id: 7, status: 'PENDING' })),
      'GET /api/posts/7': () => json(200, postFixture({ id: 7, status: 'PENDING' })),
    })
    renderPage()
    await fill()
    await userEvent.click(screen.getByRole('button', { name: 'Paylaş' }))
    await screen.findByRole('status')

    await act(() => vi.advanceTimersByTimeAsync(2000 * 40))
    expect(screen.getByRole('status')).toHaveTextContent('uzun sürüyor')
    expect(api.count('GET /api/posts/7')).toBe(30)
  })

  it('explains a rejected upload, keeps the form filled and does not create a post', async () => {
    const api = mockApi({ 'POST /api/media': () => json(413) })
    renderPage()
    await fill()
    await userEvent.click(screen.getByRole('button', { name: 'Paylaş' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('Dosya çok büyük')
    expect(screen.getByLabelText('Açıklama')).toHaveValue('gün batımı')
    expect(screen.getByRole('button', { name: 'Paylaş' })).toBeEnabled()
    expect(api.count('POST /api/posts')).toBe(0)
  })

  it('explains a rejected post and keeps the form filled', async () => {
    mockApi({ 'POST /api/media': () => uploadedFixture(), 'POST /api/posts': () => json(409, { error: 'this photo already has a post' }) })
    renderPage()
    await fill()
    await userEvent.click(screen.getByRole('button', { name: 'Paylaş' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('Bu işlem şu an yapılamıyor.')
    expect(screen.getByLabelText('Açıklama')).toHaveValue('gün batımı')
  })

  it('asks the user to try again when the photo service is down, and then sends the same key without uploading again', async () => {
    let postAnswers = [503, 201]
    const api = mockApi({
      'POST /api/media': () => uploadedFixture('posts/abc.png'),
      'POST /api/posts': () => {
        const status = postAnswers.shift()
        return status === 503 ? json(503, { error: 'photo service is unavailable, try again' }) : json(201, postFixture({ id: 7, status: 'PUBLISHED' }))
      },
    })
    renderPage()
    await fill()
    await userEvent.click(screen.getByRole('button', { name: 'Paylaş' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('Biraz sonra tekrar dene')
    expect(screen.getByLabelText('Açıklama')).toHaveValue('gün batımı')

    await userEvent.click(screen.getByRole('button', { name: 'Paylaş' }))
    expect(await screen.findByText('Gönderin yayınlandı.')).toBeInTheDocument()
    expect(api.count('POST /api/media')).toBe(1)
    expect(api.count('POST /api/posts')).toBe(2)
    expect(await api.to('POST /api/posts')[1].request.json()).toEqual({ mediaKey: 'posts/abc.png', caption: 'gün batımı' })
    postAnswers = []
  })

  it('uploads again after another photo is chosen, and after a post answer that is not "try again"', async () => {
    let upload = 0
    const api = mockApi({
      'POST /api/media': () => uploadedFixture(`posts/${(upload += 1)}.png`),
      'POST /api/posts': () => json(400, { error: 'mediaKey is not valid' }),
    })
    renderPage()
    await fill()
    await userEvent.click(screen.getByRole('button', { name: 'Paylaş' }))
    await screen.findByRole('alert')
    await userEvent.click(screen.getByRole('button', { name: 'Paylaş' }))
    await screen.findByRole('alert')

    expect(api.count('POST /api/media')).toBe(2)
    expect(await api.to('POST /api/posts')[1].request.json()).toMatchObject({ mediaKey: 'posts/2.png' })
  })

  it('says so when the photo service is down at the first step', async () => {
    const api = mockApi({ 'POST /api/media': () => json(503, { error: 'media storage is unavailable' }) })
    renderPage()
    await fill()
    await userEvent.click(screen.getByRole('button', { name: 'Paylaş' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('Biraz sonra tekrar dene')
    expect(api.count('POST /api/posts')).toBe(0)
  })

  it('shows a thumbnail of the photo that was posted, and drops it when starting over', async () => {
    mockApi({ 'POST /api/media': () => uploadedFixture(), 'POST /api/posts': () => json(201, postFixture({ id: 7, status: 'PUBLISHED' })) })
    renderPage()
    await fill()
    await userEvent.click(screen.getByRole('button', { name: 'Paylaş' }))

    expect(await screen.findByAltText('Paylaşılan fotoğraf')).toHaveAttribute('src', 'blob:preview')

    await userEvent.click(screen.getByRole('button', { name: 'Bir tane daha yükle' }))
    expect(screen.queryByAltText('Paylaşılan fotoğraf')).not.toBeInTheDocument()
  })

  it('lets the user start over after a post', async () => {
    mockApi({ 'POST /api/media': () => uploadedFixture(), 'POST /api/posts': () => json(201, postFixture({ id: 7, status: 'PUBLISHED' })) })
    renderPage()
    await fill()
    await userEvent.click(screen.getByRole('button', { name: 'Paylaş' }))
    await userEvent.click(await screen.findByRole('button', { name: 'Bir tane daha yükle' }))
    expect(screen.getByLabelText('Açıklama')).toHaveValue('')
    expect(screen.getByRole('button', { name: 'Paylaş' })).toBeDisabled()
  })
})
