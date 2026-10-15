import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ErrorBoundary } from './ErrorBoundary'

let consoleError: ReturnType<typeof vi.spyOn>
beforeEach(() => {
  consoleError = vi.spyOn(console, 'error').mockImplementation(() => {})
})
afterEach(() => {
  consoleError.mockRestore()
  vi.unstubAllGlobals()
})

function Boom({ explode = true }: { explode?: boolean }) {
  if (explode) throw new Error('render failed')
  return <p>all good</p>
}

describe('ErrorBoundary', () => {
  it('renders its children when nothing goes wrong', () => {
    render(<ErrorBoundary><Boom explode={false} /></ErrorBoundary>)
    expect(screen.getByText('all good')).toBeInTheDocument()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('shows a message instead of a white screen when a child crashes, and logs why', () => {
    render(<ErrorBoundary><Boom /></ErrorBoundary>)
    expect(screen.getByRole('alert')).toHaveTextContent('Bir şeyler ters gitti.')
    expect(screen.getByRole('button', { name: 'Sayfayı yenile' })).toBeInTheDocument()
    expect(consoleError).toHaveBeenCalledWith('page crashed', expect.objectContaining({ message: 'render failed' }), expect.any(String))
  })

  it('the reload button reloads the page', async () => {
    const reload = vi.fn()
    vi.stubGlobal('location', { ...window.location, reload })
    render(<ErrorBoundary><Boom /></ErrorBoundary>)
    await userEvent.click(screen.getByRole('button', { name: 'Sayfayı yenile' }))
    expect(reload).toHaveBeenCalledTimes(1)
  })

  it('tries again when the reset key changes, but stays failed while it does not', () => {
    const view = render(<ErrorBoundary resetKey="/a"><Boom /></ErrorBoundary>)
    expect(screen.getByRole('alert')).toBeInTheDocument()

    view.rerender(<ErrorBoundary resetKey="/a"><Boom explode={false} /></ErrorBoundary>)
    expect(screen.getByRole('alert')).toBeInTheDocument()

    view.rerender(<ErrorBoundary resetKey="/b"><Boom explode={false} /></ErrorBoundary>)
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    expect(screen.getByText('all good')).toBeInTheDocument()
  })
})
