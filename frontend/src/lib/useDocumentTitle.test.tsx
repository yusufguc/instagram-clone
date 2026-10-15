import { render } from '@testing-library/react'
import { afterEach, describe, expect, it } from 'vitest'
import { useDocumentTitle } from './useDocumentTitle'

afterEach(() => {
  document.title = ''
})

function Page({ title }: { title: string | null | undefined }) {
  useDocumentTitle(title)
  return null
}

describe('useDocumentTitle', () => {
  it('puts the page name before the site name', () => {
    render(<Page title="Bildirimler" />)
    expect(document.title).toBe('Bildirimler · InstaKlon')
  })

  it('falls back to the site name alone while there is no title yet', () => {
    render(<Page title={null} />)
    expect(document.title).toBe('InstaKlon')
    document.title = 'x'
    render(<Page title="" />)
    expect(document.title).toBe('InstaKlon')
  })

  it('follows the title as it changes', () => {
    const view = render(<Page title="Gönderi" />)
    expect(document.title).toBe('Gönderi · InstaKlon')
    view.rerender(<Page title="bob gönderisi" />)
    expect(document.title).toBe('bob gönderisi · InstaKlon')
  })
})
