package voice.core.webdav

import androidx.datastore.core.DataStore
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import voice.core.data.BookId
import voice.core.data.folders.DocumentFileWithUri
import voice.core.data.folders.RemoteBookSources
import voice.core.data.normalizeRemoteUrl
import voice.core.data.toUri

@ContributesIntoSet(AppScope::class)
@Inject
public class WebDavRemoteBookSources internal constructor(
  @WebDavBookSourcesStore private val sourcesStore: DataStore<List<WebDavBookSource>>,
) : RemoteBookSources {

  /**
   * Mappings are browsed on demand, so the scanner has nothing to import here.
   * Returning an empty list keeps the remote roots out of the scan while
   * [hasAnyBooks] still reports that mappings exist.
   */
  public override fun books(): Flow<List<DocumentFileWithUri>> {
    return sourcesStore.data.map { emptyList() }
  }

  public override suspend fun removeBookRegistration(bookId: BookId): Boolean {
    val uri = bookId.toUri()
    if (uri.scheme !in setOf("http", "https")) return false
    val targetUrl = normalizeRemoteUrl(uri.toString())

    val before = sourcesStore.data.first()
    sourcesStore.updateData { sources ->
      sources.mapNotNull { source ->
        val sourceUrl = normalizeRemoteUrl(source.url)
        val matchesSourceUrl = sourceUrl == targetUrl

        when {
          matchesSourceUrl -> {
            // Removing the registered source itself
            null
          }
          source.mode == WebDavBookSource.Mode.LibraryRoot && isCoveredByLibraryRoot(source, targetUrl) -> {
            val updatedLastExpanded = source.lastExpandedUrls.filterNot { normalizeRemoteUrl(it) == targetUrl }
            val excludedSet = source.excludedUrls.map { normalizeRemoteUrl(it) }.toSet()
            val updatedExcluded = if (targetUrl in excludedSet) {
              source.excludedUrls
            } else {
              source.excludedUrls + targetUrl
            }
            source.copy(
              lastExpandedUrls = updatedLastExpanded,
              excludedUrls = updatedExcluded,
            )
          }
          else -> source
        }
      }
    }
    // Whether any registration was actually affected: callers (e.g.
    // AudiobookFoldersImpl) fall back to local folder removal when this
    // returns false, so an untouched store must report false.
    return sourcesStore.data.first() != before
  }

  private fun isCoveredByLibraryRoot(
    source: WebDavBookSource,
    targetUrl: String,
  ): Boolean {
    val sourceUrl = normalizeRemoteUrl(source.url)
    if (targetUrl == sourceUrl || targetUrl.startsWith("$sourceUrl/")) return true
    return source.lastExpandedUrls.any { normalizeRemoteUrl(it) == targetUrl }
  }

  public override suspend fun hasAnyBooks(): Boolean {
    return sourcesStore.data.first().isNotEmpty()
  }
}
