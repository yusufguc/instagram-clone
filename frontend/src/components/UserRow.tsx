import { Link } from 'react-router'
import type { components } from '../api/schema'
import { Avatar } from './ui/Avatar'

export type UserSummary = components['schemas']['UserSummaryResponse']

// What a row needs; both search results and follow-list entries have it.
type Listed = Pick<UserSummary, 'id' | 'username' | 'privateAccount'>

export function UserList({ users }: { users: Listed[] }) {
  return (
    <ul className="divide-y divide-line overflow-hidden rounded-2xl border border-line bg-surface">
      {users.map((user) => (
        <li key={user.id}>
          <Link to={`/profil/${user.id}`} className="flex items-center gap-3 px-4 py-3 hover:bg-subtle">
            <Avatar name={user.username} id={user.id} />
            <span className="font-medium">{user.username}</span>
            {user.privateAccount && <span className="ml-auto text-xs text-muted">Gizli hesap</span>}
          </Link>
        </li>
      ))}
    </ul>
  )
}
