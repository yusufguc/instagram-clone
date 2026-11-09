import { SearchX } from 'lucide-react'
import { Link } from 'react-router'
import { buttonClass } from '../components/ui/button'
import { EmptyState } from '../components/ui/states'
import { useDocumentTitle } from '../lib/useDocumentTitle'

export default function NotFoundPage() {
  useDocumentTitle('Sayfa bulunamadı')
  return (
    <EmptyState icon={SearchX}>
      <h2 className="text-xl font-bold text-ink">Sayfa bulunamadı</h2>
      <p className="mt-2">Aradığın adres yok ya da taşınmış olabilir.</p>
      <Link to="/" className={`${buttonClass({ variant: 'primary', size: 'md' })} mt-5`}>Ana sayfaya dön</Link>
    </EmptyState>
  )
}
