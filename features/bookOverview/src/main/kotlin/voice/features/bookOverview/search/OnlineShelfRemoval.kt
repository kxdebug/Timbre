@file:Suppress("ktlint:compose:compositionlocal-allowlist")

package voice.features.bookOverview.search

import androidx.compose.runtime.staticCompositionLocalOf
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import voice.core.data.BookId
import voice.core.data.folders.ShelfFolderImporter
import voice.core.online.OnlineSourceService
import voice.core.online.OnlineUri

@Inject
@SingleIn(AppScope::class)
class OnlineShelfRemoval(
  private val service: OnlineSourceService,
  private val folders: ShelfFolderImporter,
) {
  internal fun uses(candidate: OnlineSourceService): Boolean = service === candidate

  suspend fun remove(bookId: BookId) {
    val ref = requireNotNull(OnlineUri.parseBookUri(bookId.value))
    currentCoroutineContext().ensureActive()
    // Once membership cleanup starts, leaving the dialog must not split the local removal.
    withContext(NonCancellable) {
      folders.forgetBooks(listOf(bookId))
      service.removeFromShelf(ref.key)
    }
  }
}

val LocalOnlineShelfRemoval = staticCompositionLocalOf<OnlineShelfRemoval?> { null }

@ContributesTo(AppScope::class)
interface OnlineShelfRemovalProvider {
  val onlineShelfRemoval: OnlineShelfRemoval
}
