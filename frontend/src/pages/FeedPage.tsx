import { Link } from 'react-router'
import { loadFeed } from '../feed/loaders'
import { PostListView } from '../feed/PostListView'
import { useDocumentTitle } from '../lib/useDocumentTitle'

export default function FeedPage() {
  useDocumentTitle('Akış')
  return (
    <section>
      <h2 className="sr-only">Akış</h2>
      <PostListView
        load={loadFeed}
        empty={
          <>
            Henüz akışında gönderi yok. Birilerini takip edince burada görünecek.{' '}
            <Link to="/kesfet" className="font-medium text-neutral-900 underline">Keşfet'e göz at</Link>.
          </>
        }
      />
    </section>
  )
}
