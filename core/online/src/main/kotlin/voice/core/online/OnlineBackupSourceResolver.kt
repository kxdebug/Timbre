package voice.core.online

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import voice.core.data.backup.BackupBookBlocker
import voice.core.data.backup.BackupBookOrigin
import voice.core.data.backup.BackupBookOriginResolver
import voice.core.data.backup.BackupBookOriginState

/**
 * Answers for the `online://book/...` ids of a backup.
 *
 * An online book never reaches the Room table: [OnlineShelfBackupContributor]
 * writes it back to the shelf on restore, so the book returns whatever state
 * its source is in. The source only decides whether it can be played
 * afterwards, which is why [BackupBookBlocker.OnlineSourceUnavailable] is a
 * warning on top of a book that still comes back.
 */
internal class OnlineBackupSourceResolver(private val service: OnlineSourceService) : BackupBookOriginResolver {

  override suspend fun resolve(bookIds: List<String>): Map<String, BackupBookOriginState> {
    val owned = bookIds.mapNotNull { id -> OnlineUri.parseBookUri(id)?.let { id to it } }
    if (owned.isEmpty()) return emptyMap()
    return owned.associate { (id, ref) ->
      id to BackupBookOriginState(
        origin = BackupBookOrigin.Online(ref.source),
        blocker = if (service.isSourceAvailable(ref.source)) null else BackupBookBlocker.OnlineSourceUnavailable,
      )
    }
  }
}

@ContributesTo(AppScope::class)
public interface OnlineRestoreAnalysisGraph {

  @Provides
  @IntoSet
  public fun onlineBackupSourceResolver(service: OnlineSourceService): BackupBookOriginResolver {
    return OnlineBackupSourceResolver(service)
  }
}
