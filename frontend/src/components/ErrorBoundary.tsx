import { Component, type ErrorInfo, type ReactNode } from 'react'

type Props = {
  children: ReactNode
  /** When this changes (the route, say) a crashed page is given a fresh try. */
  resetKey?: string
}

type State = { failed: boolean; resetKey?: string }

// A page that throws while rendering would otherwise take the whole app down to a white screen.
export class ErrorBoundary extends Component<Props, State> {
  state: State = { failed: false, resetKey: this.props.resetKey }

  static getDerivedStateFromError(): Partial<State> {
    return { failed: true }
  }

  static getDerivedStateFromProps(props: Props, state: State): Partial<State> | null {
    return props.resetKey !== state.resetKey ? { failed: false, resetKey: props.resetKey } : null
  }

  componentDidCatch(error: Error, info: ErrorInfo) {
    console.error('page crashed', error, info.componentStack)
  }

  render() {
    if (!this.state.failed) return this.props.children
    return (
      <div className="p-6 text-center">
        <p role="alert" className="text-neutral-800">Bir şeyler ters gitti. Sayfayı yenilemeyi dene.</p>
        <button type="button" onClick={() => window.location.reload()}
          className="mt-3 rounded-md bg-neutral-900 px-3 py-2 text-sm font-medium text-white">
          Sayfayı yenile
        </button>
      </div>
    )
  }
}
