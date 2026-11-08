import { NavLink } from 'react-router'

const tabClass = ({ isActive }: { isActive: boolean }) =>
  isActive ? 'font-semibold text-ink' : 'text-muted hover:text-ink'

export function AdminTabs() {
  return (
    <nav aria-label="Yönetim bölümleri" className="mt-2 flex gap-4 text-sm">
      <NavLink to="/yonetim" end className={tabClass}>Kuyruk</NavLink>
      <NavLink to="/yonetim/reddedilenler" className={tabClass}>Reddedilenler</NavLink>
    </nav>
  )
}
