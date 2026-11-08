import { Link } from 'react-router'
import type { components } from '../api/schema'

export type UserSummary = components['schemas']['UserSummaryResponse']

// What a row needs; both search results and follow-list entries have it.
type Listed = Pick<UserSummary, 'id' | 'username' | 'privateAccount'>

export function UserList({ users }: { users: Listed[] }) {
  return (
    <ul className="divide-y divide-line rounded-lg border border-line bg-surface">
      {users.map((user) => (
        <li key={user.id}>
          <Link to={`/profil/${user.id}`} className="flex items-center justify-between px-4 py-3 hover:bg-canvas">
            <span className="font-medium">{user.username}</span>
            {user.privateAccount && <span className="text-xs text-muted">Gizli hesap</span>}
          </Link>
        </li>
      ))}
    </ul>
  )
}
