package voice.core.webdav

import androidx.datastore.core.DataStore
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import kotlinx.coroutines.flow.first
import voice.core.data.backup.BackupBookMountFilter
import voice.core.data.normalizeRemoteUrl

/**
 * Answers for the `http(s)://` ids whether a mapped folder still covers them.
 *
 * A WebDAV book is created by [WebDavPlayback.prepare] and stays active after
 * its folder is removed from the shelf, so the id alone says nothing about
 * whether the user can still reach it. The mapped folders are the only
 * authority: an id below one of them is mounted, anything else is a leftover.
 */
internal class WebDavBackupMountFilter(private val sourcesStore: DataStore<List<WebDavBookSource>>) : BackupBookMountFilter {

  override suspend fun mountState(bookIds: List<String>): Map<String, Boolean> {
    val owned = bookIds.filter { it.isRemoteWebDavId() }
    if (owned.isEmpty()) return emptyMap()
    val roots = sourcesStore.data.first().map { normalizeRemoteUrl(it.url) }
    return owned.associateWith { id -> roots.any { it.covers(normalizeRemoteUrl(id)) } }
  }

  private fun String.isRemoteWebDavId(): Boolean {
    return startsWith("http://", ignoreCase = true) || startsWith("https://", ignoreCase = true)
  }

  private fun String.covers(url: String): Boolean = url == this || url.startsWith("$this/")
}

@ContributesTo(AppScope::class)
public interface WebDavBackupMountGraph {

  @Provides
  @IntoSet
  public fun webDavBackupMountFilter(@WebDavBookSourcesStore sourcesStore: DataStore<List<WebDavBookSource>>): BackupBookMountFilter =
    WebDavBackupMountFilter(sourcesStore)
}
