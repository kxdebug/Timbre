package voice.core.cloudDrive

import android.app.Application
import android.net.Uri
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import kotlinx.coroutines.flow.first
import voice.core.data.backup.BackupBookBlocker
import voice.core.data.backup.BackupBookOrigin
import voice.core.data.backup.BackupBookOriginResolver
import voice.core.data.backup.BackupBookOriginState

/**
 * Answers for the `cloud://` ids of a backup.
 *
 * All three facts a restore needs are local. The account counts as signed in
 * when [CloudDriveLibrary.accounts] lists it, which already filters out
 * accounts whose cookie was cleared. The folder counts as mounted when
 * [CloudDriveLibrary.mappings] holds it. The book itself only exists after the
 * folder was opened and one of its audio files was played
 * ([CloudDrivePlayback.prepare]); mapping alone never creates a book, because
 * cloud directories are not registered with the scanner.
 */
internal class CloudDriveBackupSourceResolver(
  private val library: CloudDriveLibrary,
  private val application: Application,
) : BackupBookOriginResolver {

  override suspend fun resolve(bookIds: List<String>): Map<String, BackupBookOriginState> {
    val owned = bookIds.mapNotNull { id -> CloudDriveUri.parse(Uri.parse(id))?.let { id to it } }
    if (owned.isEmpty()) return emptyMap()
    val accounts = library.accounts().first()
    val mappings = library.mappings().first()
    // One pass per account instead of one per book: the breadcrumb is built
    // from the whole folder tree, which does not change between books.
    val paths = owned.groupBy({ it.second.accountId }, { it.second.fileId })
      .flatMap { (accountId, fileIds) ->
        library.folderPaths(accountId, fileIds).map { (fileId, path) -> (accountId to fileId) to path }
      }
      .toMap()
    return owned.associate { (id, ref) ->
      val account = accounts.firstOrNull { it.id == ref.accountId }
      val mapping = mappings.firstOrNull { it.accountId == ref.accountId && it.entry.id == ref.fileId }
      id to BackupBookOriginState(
        origin = BackupBookOrigin.Cloud(
          providerId = ref.providerId,
          providerName = providerName(ref.providerId),
          accountName = account?.name,
          accountId = account?.id,
          entryId = ref.fileId,
          entryName = paths[ref.accountId to ref.fileId] ?: mapping?.entry?.name,
        ),
        blocker = when {
          account == null -> BackupBookBlocker.CloudAccountSignedOut
          mapping == null -> BackupBookBlocker.CloudFolderNotMapped
          else -> null
        },
      )
    }
  }

  /** The localized provider name, or null when its module is not installed. */
  private fun providerName(providerId: String): String? {
    val res = library.providers.firstOrNull { it.id == providerId }?.displayNameRes ?: return null
    return runCatching { application.getString(res) }.getOrNull()
  }
}

@ContributesTo(AppScope::class)
public interface CloudDriveBackupSourceGraph {

  @Provides
  @IntoSet
  public fun cloudDriveBackupSourceResolver(
    library: CloudDriveLibrary,
    application: Application,
  ): BackupBookOriginResolver {
    return CloudDriveBackupSourceResolver(library, application)
  }
}
