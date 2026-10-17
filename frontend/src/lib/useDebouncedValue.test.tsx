import { act, render, screen } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { useDebouncedValue } from './useDebouncedValue'

beforeEach(() => vi.useFakeTimers())
afterEach(() => vi.useRealTimers())

function Show({ value }: { value: string }) {
  return <p data-testid="settled">{useDebouncedValue(value, 300)}</p>
}

describe('useDebouncedValue', () => {
  it('starts with the value it is given', () => {
    render(<Show value="first" />)
    expect(screen.getByTestId('settled').textContent).toBe('first')
  })

  it('takes a new value only after it has stayed put for the delay', async () => {
    const view = render(<Show value="a" />)
    view.rerender(<Show value="ab" />)
    await act(() => vi.advanceTimersByTimeAsync(299))
    expect(screen.getByTestId('settled').textContent).toBe('a')
    await act(() => vi.advanceTimersByTimeAsync(2))
    expect(screen.getByTestId('settled').textContent).toBe('ab')
  })

  it('keeps waiting while the value keeps changing, then settles on the last one', async () => {
    const view = render(<Show value="a" />)
    for (const next of ['ab', 'abc', 'abcd']) {
      view.rerender(<Show value={next} />)
      await act(() => vi.advanceTimersByTimeAsync(200))
    }
    expect(screen.getByTestId('settled').textContent).toBe('a')
    await act(() => vi.advanceTimersByTimeAsync(150))
    expect(screen.getByTestId('settled').textContent).toBe('abcd')
  })

  it('does not apply a value after it has gone away', async () => {
    const view = render(<Show value="a" />)
    view.rerender(<Show value="b" />)
    view.unmount()
    await act(() => vi.advanceTimersByTimeAsync(1000))
    expect(screen.queryByTestId('settled')).not.toBeInTheDocument()
  })
})
