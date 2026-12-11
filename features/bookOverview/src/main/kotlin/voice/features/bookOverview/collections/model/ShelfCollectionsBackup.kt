package voice.features.bookOverview.collections.model

import kotlinx.serialization.Serializable

@Serializable
internal data class ShelfCollectionsBackup(
  val collections: List<ShelfCollectionBackupEntry>,
  val bookFolders: List<ShelfBookFolderBackupEntry>,
)

@Serializable
internal data class ShelfCollectionBackupEntry(
  val id: String,
  val name: String,
  /** 0 in backups written before folder renames were tracked. */
  val updatedAt: Long = 0,
)

@Serializable
internal data class ShelfBookFolderBackupEntry(
  val bookId: String,
  val folderId: String?,
)

internal data class ShelfCollectionsBackupResult(
  val restored: Int,
  val warnings: List<String>,
)

/**
 * A backup folder that is not on this device under its own id or name, but
 * whose books already sit together in one local folder: the folder was deleted
 * and recreated (and possibly renamed) after the backup was written.
 *
 * Restoring it as a new folder would leave a twin next to the folder the user
 * now uses, so the restore asks whether to merge its books into [localFolderId]
 * instead.
 */
internal data class ShelfFolderConflict(
  val backupFolderId: String,
  val backupFolderName: String,
  val localFolderId: String,
  val localFolderName: String,
  /** How many of the backup folder's books already live in the local folder. */
  val sharedBooks: Int,
  /** How many of the backup folder's books resolve to a book on this device. */
  val totalBooks: Int,
)
