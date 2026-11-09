import { NavLink } from 'react-router'

const tabClass = ({ isActive }: { isActive: boolean }) =>
  `rounded-lg px-3 py-1.5 focus-visible:outline-2 focus-visible:outline-accent ${
    isActive ? 'bg-surface font-semibold text-ink shadow-sm' : 'text-muted hover:text-ink'
  }`

export function AdminTabs() {
  return (
    <nav aria-label="Yönetim bölümleri" className="mt-3 inline-flex rounded-xl bg-subtle p-1 text-sm">
      <NavLink to="/yonetim" end className={tabClass}>Kuyruk</NavLink>
      <NavLink to="/yonetim/reddedilenler" className={tabClass}>Reddedilenler</NavLink>
    </nav>
  )
}
