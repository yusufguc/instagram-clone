import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { useState } from 'react'
import { MemoryRouter } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { json, mockApi, postFixture } from '../test/mockApi'
import { PostCard, type Post } from './PostCard'

afterEach(() => vi.unstubAllGlobals())

function Harness({ initial, onStale = () => {} }: { initial: Post; onStale?: () => void }) {
  const [post, setPost] = useState(initial)
  return (
    <MemoryRouter>
      <PostCard post={post} onChange={setPost} onStale={onStale} onImageError={() => {}} />
    </MemoryRouter>
  )
}

const card = (overrides = {}) => postFixture(overrides) as Post

describe('PostCard', () => {
  it('links the author name to their profile', () => {
    render(<Harness initial={card({ userId: 7, authorUsername: 'carol' })} />)
    expect(screen.getByRole('link', { name: 'carol' })).toHaveAttribute('href', '/profil/7')
  })

  it('links the comment count to the post page', () => {
    render(<Harness initial={card({ id: 42, commentCount: 5 })} />)
    expect(screen.getByRole('link', { name: '5 yorum' })).toHaveAttribute('href', '/gonderi/42')
  })

  it('shows who posted, what, how it is doing and when', () => {
    render(<Harness initial={card({ createdAt: new Date().toISOString() })} />)

    expect(screen.getAllByText('bob')).toHaveLength(2) // header and caption
    expect(screen.getByText('a day at the lake')).toBeInTheDocument()
    expect(screen.getByText('3 beğeni')).toBeInTheDocument()
    expect(screen.getByText('2 yorum')).toBeInTheDocument()
    expect(screen.getByText('şimdi')).toBeInTheDocument()
    expect(screen.getByRole('img', { name: /bob gönderisi: a day at the lake/ })).toHaveAttribute(
      'src', expect.stringContaining('/posts/1.png'))
  })

  it('does not offer a like on a post that is not published, but still lets a like be taken back', () => {
    const { unmount } = render(<Harness initial={card({ status: 'FLAGGED', likedByMe: false })} />)
    expect(screen.getByRole('button', { name: 'Beğen' })).toBeDisabled()
    unmount()

    render(<Harness initial={card({ status: 'REJECTED', likedByMe: true })} />)
    expect(screen.getByRole('button', { name: 'Beğenmekten vazgeç' })).toBeEnabled()
  })

  it('shows a placeholder when the post has no image', () => {
    render(<Harness initial={card({ imageUrl: undefined })} />)

    expect(screen.getByRole('img', { name: 'Görsel yok' })).toBeInTheDocument()
  })

  it('likes at once, then settles on the count the server reports', async () => {
    let answer: (response: Response) => void = () => {}
    const api = mockApi({
      'POST /api/posts/1/like': () => new Promise<Response>((resolve) => { answer = resolve }),
    })
    render(<Harness initial={card()} />)

    await userEvent.setup().click(screen.getByRole('button', { name: 'Beğen' }))

    // before the server has answered
    expect(screen.getByRole('button', { name: 'Beğenmekten vazgeç' })).toHaveAttribute('aria-pressed', 'true')
    expect(screen.getByText('4 beğeni')).toBeInTheDocument()

    answer(json(200, { liked: true, likeCount: 7 })) // someone else liked it meanwhile
    expect(await screen.findByText('7 beğeni')).toBeInTheDocument()
    expect(api.count('POST /api/posts/1/like')).toBe(1)
  })

  it('unlikes through DELETE and lowers the count', async () => {
    const api = mockApi({ 'DELETE /api/posts/1/like': () => json(200, { liked: false, likeCount: 2 }) })
    render(<Harness initial={card({ likedByMe: true })} />)

    await userEvent.setup().click(screen.getByRole('button', { name: 'Beğenmekten vazgeç' }))

    expect(await screen.findByText('2 beğeni')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Beğen' })).toHaveAttribute('aria-pressed', 'false')
    expect(api.count('DELETE /api/posts/1/like')).toBe(1)
  })

  it('takes the like back and says so when the server fails, and lets the user retry', async () => {
    const responses = [() => json(500), () => json(200, { liked: true, likeCount: 4 })]
    mockApi({ 'POST /api/posts/1/like': () => responses.shift()!() })
    render(<Harness initial={card()} />)
    const person = userEvent.setup()

    await person.click(screen.getByRole('button', { name: 'Beğen' }))

    expect(await screen.findByRole('alert')).toHaveTextContent('Beğeni kaydedilemedi')
    expect(screen.getByText('3 beğeni')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Beğen' })).toBeEnabled()

    await person.click(screen.getByRole('button', { name: 'Beğen' }))
    expect(await screen.findByText('4 beğeni')).toBeInTheDocument()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('takes the like back when the request cannot be sent at all', async () => {
    mockApi({ 'POST /api/posts/1/like': () => { throw new TypeError('Failed to fetch') } })
    render(<Harness initial={card()} />)

    await userEvent.setup().click(screen.getByRole('button', { name: 'Beğen' }))

    expect(await screen.findByRole('alert')).toBeInTheDocument()
    expect(screen.getByText('3 beğeni')).toBeInTheDocument()
  })

  it('asks the list to refetch when the server says the like already exists (409)', async () => {
    mockApi({ 'POST /api/posts/1/like': () => json(409, { error: 'already liked: 1' }) })
    const onStale = vi.fn()
    render(<Harness initial={card()} onStale={onStale} />)

    await userEvent.setup().click(screen.getByRole('button', { name: 'Beğen' }))

    await vi.waitFor(() => expect(onStale).toHaveBeenCalledTimes(1))
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('sends one request however many times the button is hit while it is pending', async () => {
    let answer: (response: Response) => void = () => {}
    const api = mockApi({
      'POST /api/posts/1/like': () => new Promise<Response>((resolve) => { answer = resolve }),
    })
    render(<Harness initial={card()} />)
    const person = userEvent.setup()
    const button = screen.getByRole('button', { name: 'Beğen' })

    await person.click(button)
    await person.click(screen.getByRole('button', { name: 'Beğenmekten vazgeç' }))
    await person.click(screen.getByRole('button', { name: 'Beğenmekten vazgeç' }))
    answer(json(200, { liked: true, likeCount: 4 }))

    expect(await screen.findByText('4 beğeni')).toBeInTheDocument()
    expect(api.count('POST /api/posts/1/like')).toBe(1)
    expect(api.count('DELETE /api/posts/1/like')).toBe(0)
  })
})
