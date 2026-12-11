package voice.core.webdav

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import voice.core.data.backup.BackupBookPreparer
import voice.core.data.isAudioFileName
import voice.core.data.normalizeRemoteUrl

/**
 * Makes a backed up `http(s)://` book restorable here.
 *
 * The folder is mapped first so the shelf shows where the book came from, then
 * the folder is listed and [WebDavPlayback.prepare] writes the book record the
 * restore merges into. The backup only carries the id and the folder name, so
 * the server that owns the url is looked up by its base url.
 */
internal class WebDavBackupBookPreparer(
  private val library: WebDavLibrary,
  private val playback: WebDavPlayback,
) : BackupBookPreparer {

  override suspend fun prepare(
    bookId: String,
    name: String,
  ): Boolean {
    if (!bookId.isRemoteWebDavId()) return false
    return try {
      val url = normalizeRemoteUrl(bookId)
      val server = library.servers().first().firstOrNull { url.belongsTo(it.baseUrl) } ?: return false
      val entries = library.list(server.id, url)
      val audio = entries.firstOrNull { !it.isDirectory && it.name.isAudioFileName() } ?: return false
      // Build the record before mapping the folder: a shelf shortcut that opens
      // onto a playlist nobody could create is worse than no shortcut at all.
      val _ = playback.prepare(server.id, url, name, entries, audio.url)
      library.mapFolder(server.id, url, name)
      true
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (_: Exception) {
      false
    }
  }

  private fun String.isRemoteWebDavId(): Boolean {
    return startsWith("http://", ignoreCase = true) || startsWith("https://", ignoreCase = true)
  }

  private fun String.belongsTo(prefix: String): Boolean {
    val root = prefix.trimEnd('/')
    return this == root || startsWith("$root/")
  }
}

@ContributesTo(AppScope::class)
public interface WebDavBackupBookPreparerGraph {

  @Provides
  @IntoSet
  public fun webDavBackupBookPreparer(
    library: WebDavLibrary,
    playback: WebDavPlayback,
  ): BackupBookPreparer {
    return WebDavBackupBookPreparer(library, playback)
  }
}
