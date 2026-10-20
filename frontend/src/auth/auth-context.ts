import { createContext } from 'react'
import type { components } from '../api/schema'

export type CurrentUser = components['schemas']['UserResponse']

export type AuthState =
  | { status: 'loading' }
  // sessionExpired: the user WAS signed in and the server stopped accepting the session (not a first visit, not a sign-out)
  | { status: 'anonymous'; sessionExpired?: boolean }
  // The server could not be reached while starting: we do not know whether there is a session, so neither the
  // sign-in page nor the app is right; the user is told and can try again.
  | { status: 'unavailable' }
  | { status: 'authenticated'; user: CurrentUser }

export type AuthContextValue = {
  state: AuthState
  login: (email: string, password: string) => Promise<void>
  register: (username: string, email: string, password: string) => Promise<void>
  logout: () => Promise<void>
  /** Try starting again after the server could not be reached. */
  retry: () => void
}

export const AuthContext = createContext<AuthContextValue | null>(null)
