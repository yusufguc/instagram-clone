import { render } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { Avatar } from './Avatar'

describe('Avatar', () => {
  it('shows the uppercase initial and hides itself from assistive tech', () => {
    const { container } = render(<Avatar name="ayşe" id={3} />)
    const el = container.firstElementChild as HTMLElement
    expect(el).toHaveTextContent('A')
    expect(el).toHaveAttribute('aria-hidden', 'true')
  })

  it('keeps the same color for the same id and varies across ids', () => {
    const color = (id: number) => (render(<Avatar name="x" id={id} />).container.firstElementChild as HTMLElement).style.backgroundColor
    expect(color(4)).toBe(color(4))
    expect(color(1)).not.toBe(color(2))
  })
})
