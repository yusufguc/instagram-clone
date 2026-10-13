import { useContext } from 'react'
import { InboxContext, type InboxValue } from './inbox-context'

export function useInbox(): InboxValue {
  const value = useContext(InboxContext)
  if (!value) throw new Error('useInbox must be used inside <InboxProvider>')
  return value
}
