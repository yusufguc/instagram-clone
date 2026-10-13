import { createContext } from 'react'

export type InboxValue = {
  /** Unread notifications plus follow requests waiting for an answer. */
  total: number
  /** Ask the server again, e.g. after something on screen changed the counts. */
  refresh: () => void
}

export const InboxContext = createContext<InboxValue | null>(null)
