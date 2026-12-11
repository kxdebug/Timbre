package voice.core.data.folders

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import voice.core.data.BookId

@ContributesBinding(AppScope::class)
@Inject
public class CombinedRemoteBookSources(private val sources: Set<@JvmSuppressWildcards RemoteBookSources>) : RemoteBookSources {
  override fun books(): Flow<List<DocumentFileWithUri>> {
    if (sources.isEmpty()) return flowOf(emptyList())
    // Preserve failures: a partial list must never look like a complete snapshot
    // to a scanner that deactivates books absent from the returned list.
    return combine(sources.map { it.books() }) { lists ->
      lists.flatMap { it }.distinctBy { BookId(it.uri) }
    }
  }

  override suspend fun removeBookRegistration(bookId: BookId): Boolean {
    var removed = false
    for (source in sources) {
      if (source.removeBookRegistration(bookId)) removed = true
    }
    return removed
  }

  override suspend fun hasAnyBooks(): Boolean {
    for (source in sources) {
      if (source.hasAnyBooks()) return true
    }
    return false
  }
}
