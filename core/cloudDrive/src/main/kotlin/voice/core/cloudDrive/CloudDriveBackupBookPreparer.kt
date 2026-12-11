package voice.core.cloudDrive

import android.net.Uri
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import voice.core.data.backup.BackupBookPreparer
import voice.core.data.isAudioFileName
import voice.core.logging.api.Logger

/**
 * Makes a backed up `cloud://` book restorable here.
 *
 * The backup carries the flat folder id and the folder name, which is all
 * [CloudDriveLibrary.mapFolder] needs. The folder is then browsed and
 * [CloudDrivePlayback.prepare] writes the book record the restore merges into.
 * Nothing can be prepared while the account is signed out.
 */
internal class CloudDriveBackupBookPreparer(
  private val library: CloudDriveLibrary,
  private val playback: CloudDrivePlayback,
) : BackupBookPreparer {

  override suspend fun prepare(
    bookId: String,
    name: String,
  ): Boolean {
    val ref = CloudDriveUri.parse(Uri.parse(bookId))
    if (ref == null) {
      Logger.d("Cloud drive restore cannot parse the book id $bookId")
      return false
    }
    return try {
      val account = library.accounts().first().firstOrNull { it.id == ref.accountId }
      if (account == null) {
        Logger.d("Cloud drive restore has no signed in account ${ref.accountId}")
        return false
      }
      // List before mapping: a folder that cannot be listed must not leave a
      // shelf shortcut behind, because the entry would open onto an error.
      val entries = library.browse(account.id, ref.fileId)
      val audio = entries.firstOrNull { !it.isDirectory && it.name.isAudioFileName() }
      if (audio == null) {
        Logger.d("Cloud drive restore found no audio in ${ref.fileId}")
        return false
      }
      val folder = CloudDriveEntry(ref.fileId, name, isDirectory = true)
      library.mapFolder(account.id, folder)
      val _ = playback.prepare(account.id, folder, entries, audio)
      true
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (error: Exception) {
      Logger.w(error, "Cloud drive restore could not prepare $bookId")
      false
    }
  }
}

@ContributesTo(AppScope::class)
public interface CloudDriveBackupBookPreparerGraph {

  @Provides
  @IntoSet
  public fun cloudDriveBackupBookPreparer(
    library: CloudDriveLibrary,
    playback: CloudDrivePlayback,
  ): BackupBookPreparer {
    return CloudDriveBackupBookPreparer(library, playback)
  }
}
