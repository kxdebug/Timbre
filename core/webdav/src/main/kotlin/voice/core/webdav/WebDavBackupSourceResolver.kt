package voice.core.webdav

import androidx.datastore.core.DataStore
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import kotlinx.coroutines.flow.first
import voice.core.data.backup.BackupBookBlocker
import voice.core.data.backup.BackupBookOrigin
import voice.core.data.backup.BackupBookOriginResolver
import voice.core.data.backup.BackupBookOriginState
import voice.core.data.normalizeRemoteUrl

/**
 * Answers for the `http(s)://` ids of a backup.
 *
 * A WebDAV book is created by [WebDavPlayback.prepare], which only runs when
 * the user opens the folder and starts one of its audio files. Mapping the
 * folder is not enough, and the scanner never imports mappings
 * ([WebDavRemoteBookSources.books] returns an empty list), so a backed up
 * WebDAV book that is missing here always needs that same step again.
 *
 * [serverName] is only a display hint: a backup from another device may address
 * the same NAS through a different host, so it is null when no configured
 * server owns the id.
 */
internal class WebDavBackupSourceResolver(
  private val sourcesStore: DataStore<List<WebDavBookSource>>,
  private val serversStore: DataStore<List<WebDavServer>>,
) : BackupBookOriginResolver {

  override suspend fun resolve(bookIds: List<String>): Map<String, BackupBookOriginState> {
    val owned = bookIds.filter { it.isRemoteWebDavId() }
    if (owned.isEmpty()) return emptyMap()
    val sources = sourcesStore.data.first()
    val servers = serversStore.data.first().associateBy { it.id }
    return owned.associateWith { id ->
      val url = normalizeRemoteUrl(id)
      val source = sources.firstOrNull { it.covers(url) }
      BackupBookOriginState(
        origin = BackupBookOrigin.WebDav(
          serverName = source?.let { servers[it.serverId]?.name },
          serverId = source?.serverId,
          folderUrl = url,
        ),
        blocker = BackupBookBlocker.WebDavBookNotOpened,
      )
    }
  }

  private fun String.isRemoteWebDavId(): Boolean {
    return startsWith("http://", ignoreCase = true) || startsWith("https://", ignoreCase = true)
  }

  private fun WebDavBookSource.covers(url: String): Boolean {
    val root = normalizeRemoteUrl(this.url)
    return url == root || url.startsWith("$root/")
  }
}

@ContributesTo(AppScope::class)
public interface WebDavBackupSourceGraph {

  @Provides
  @IntoSet
  public fun webDavBackupSourceResolver(
    @WebDavBookSourcesStore sourcesStore: DataStore<List<WebDavBookSource>>,
    @WebDavServersStore serversStore: DataStore<List<WebDavServer>>,
  ): BackupBookOriginResolver {
    return WebDavBackupSourceResolver(sourcesStore, serversStore)
  }
}
