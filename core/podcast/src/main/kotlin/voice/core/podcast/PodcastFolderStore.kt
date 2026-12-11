package voice.core.podcast

import androidx.datastore.core.DataStore
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import voice.core.logging.api.Logger
import java.util.UUID

/**
 * Persists the RSS subscription folders.
 *
 * Kept apart from the feed store on purpose: a folder rename must not rewrite
 * the (potentially thousands of episodes long) subscription file, and a broken
 * folder file must leave the subscriptions readable instead of taking them
 * down with it.
 */
@Inject
@SingleIn(AppScope::class)
public class PodcastFolderStore internal constructor(
  private val dataStore: DataStore<PodcastFoldersState>,
) {

  private val editMutex = Mutex()

  public val state: Flow<PodcastFoldersState> = dataStore.data

  public suspend fun current(): PodcastFoldersState = dataStore.data.first()

  /**
   * Creates a folder, or returns the id of the existing one with the same name.
   * Re-creating by name keeps a repeated OPML import from producing twins.
   */
  public suspend fun create(name: String): String {
    require(isValidPodcastFolderName(name)) { "Invalid folder name" }
    val trimmed = name.trim()
    return editMutex.withLock {
      var id: String? = null
      val _ = dataStore.updateData { current ->
        val existing = current.folders.firstOrNull { isSamePodcastFolderName(it.name, trimmed) }
        if (existing != null) {
          id = existing.id
          current
        } else {
          val created = PodcastFolder(
            id = UUID.randomUUID().toString(),
            name = trimmed,
            createdAt = System.currentTimeMillis(),
          )
          id = created.id
          current.copy(folders = current.folders + created)
        }
      }
      requireNotNull(id) { "Folder creation produced no id" }
    }
  }

  /** Renames [id]; false when the folder is gone or the name is taken by another one. */
  public suspend fun rename(
    id: String,
    name: String,
  ): Boolean {
    require(isValidPodcastFolderName(name)) { "Invalid folder name" }
    val trimmed = name.trim()
    return editMutex.withLock {
      var renamed = false
      val _ = dataStore.updateData { current ->
        val target = current.folders.firstOrNull { it.id == id }
        val taken = current.folders.any { it.id != id && isSamePodcastFolderName(it.name, trimmed) }
        if (target == null || taken) {
          current
        } else {
          renamed = true
          current.copy(
            folders = current.folders.map { if (it.id == id) it.copy(name = trimmed) else it },
          )
        }
      }
      renamed
    }
  }

  /**
   * Deletes [ids]. Their feeds are not touched: the memberships pointing at the
   * deleted folders are dropped, so those subscriptions fall back to
   * "uncategorised" instead of disappearing with the folder.
   */
  public suspend fun delete(ids: Collection<String>): Int {
    if (ids.isEmpty()) return 0
    val selected = ids.toSet()
    return editMutex.withLock {
      var removed = 0
      val _ = dataStore.updateData { current ->
        val live = current.folders.filterNot { it.id in selected }
        removed = current.folders.size - live.size
        if (removed == 0) {
          current
        } else {
          current.copy(
            folders = live,
            feedFolders = current.feedFolders.filterValues { it !in selected },
          )
        }
      }
      removed
    }
  }

  /** Moves [feedIds] into [folderId], or out of every folder when it is null. */
  public suspend fun moveFeeds(
    feedIds: Collection<String>,
    folderId: String?,
  ): Boolean {
    if (feedIds.isEmpty()) return false
    val selected = feedIds.toSet()
    return editMutex.withLock {
      var moved = false
      val _ = dataStore.updateData { current ->
        if (folderId != null && current.folders.none { it.id == folderId }) {
          current
        } else {
          val next = if (folderId == null) {
            current.feedFolders - selected
          } else {
            current.feedFolders + selected.associateWith { folderId }
          }
          if (next == current.feedFolders) {
            current
          } else {
            moved = true
            current.copy(feedFolders = next)
          }
        }
      }
      moved
    }
  }

  /**
   * Drops the folder membership of unsubscribed feeds.
   *
   * A feed id is derived from its url, so re-subscribing the same show later
   * reuses the id: without this, the new subscription would silently reappear
   * inside the folder the user removed it from.
   */
  public suspend fun forgetFeeds(feedIds: Collection<String>) {
    if (feedIds.isEmpty()) return
    val selected = feedIds.toSet()
    editMutex.withLock {
      val _ = dataStore.updateData { current ->
        if (current.feedFolders.keys.none { it in selected }) {
          current
        } else {
          current.copy(feedFolders = current.feedFolders - selected)
        }
      }
    }
  }

  /**
   * Drops memberships whose feed is no longer subscribed. Run at app start so a
   * feed deleted outside the normal path cannot leave a phantom membership.
   */
  public suspend fun prune(liveFeedIds: Set<String>) {
    editMutex.withLock {
      val _ = dataStore.updateData { current ->
        val next = current.feedFolders.filterKeys { it in liveFeedIds }
        if (next == current.feedFolders) current else current.copy(feedFolders = next)
      }
    }
  }
}

/**
 * Runs a folder write that must not fail its caller, logging a failure instead.
 * Returns Unit on purpose: every caller only cares that the attempt happened,
 * and a folder is bookkeeping next to the subscription it labels.
 */
internal inline fun runFolderWrite(
  label: String,
  block: () -> Unit,
) {
  runCatching(block)
    .onFailure { Logger.w(it, "Podcast folder operation failed: $label") }
}
