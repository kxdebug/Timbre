package voice.core.cloudDrive

import android.net.Uri
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import voice.core.data.backup.BackupBookMountFilter

/**
 * Answers for the `cloud://` ids whether a mapped folder still reaches them.
 *
 * A cloud book id is a flat `accountId/fileId` pair, so the folder it was
 * played in cannot be derived from the id alone. The cached folder tree is the
 * authority instead: playing a file always browses its folder first, so every
 * folder a book can live in is reachable from the current mappings through
 * [CloudDriveLibrary.mappedFolderIds]. Once the mapping is removed the whole
 * subtree becomes unreachable, which is exactly what a backup has to exclude.
 */
internal class CloudDriveBackupMountFilter(private val library: CloudDriveLibrary) : BackupBookMountFilter {

  override suspend fun mountState(bookIds: List<String>): Map<String, Boolean> {
    val owned = bookIds.mapNotNull { id -> CloudDriveUri.parse(Uri.parse(id))?.let { id to it } }
    if (owned.isEmpty()) return emptyMap()
    val mounted = library.mappedFolderIds()
    return owned.associate { (id, ref) -> id to (ref.accountId to ref.fileId in mounted) }
  }
}

@ContributesTo(AppScope::class)
public interface CloudDriveBackupMountGraph {

  @Provides
  @IntoSet
  public fun cloudDriveBackupMountFilter(library: CloudDriveLibrary): BackupBookMountFilter {
    return CloudDriveBackupMountFilter(library)
  }
}
