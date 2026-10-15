import { Link } from 'react-router'
import { useDocumentTitle } from '../lib/useDocumentTitle'

export default function NotFoundPage() {
  useDocumentTitle('Sayfa bulunamadı')
  return (
    <div className="p-6 text-center">
      <h2 className="text-lg font-semibold">Sayfa bulunamadı</h2>
      <p className="mt-2 text-neutral-600">Aradığın adres yok ya da taşınmış olabilir.</p>
      <Link to="/" className="mt-3 inline-block text-sm underline">Ana sayfaya dön</Link>
    </div>
  )
}
