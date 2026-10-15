import { loadDiscover } from '../feed/loaders'
import { PostListView } from '../feed/PostListView'

export default function DiscoverPage() {
  return (
    <section>
      <h2 className="sr-only">Keşfet</h2>
      <PostListView load={loadDiscover} mode="grow" empty="Henüz keşfedilecek gönderi yok." />
    </section>
  )
}
