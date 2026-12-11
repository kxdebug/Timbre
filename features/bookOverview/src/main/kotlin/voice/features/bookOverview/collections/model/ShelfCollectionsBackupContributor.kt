package voice.features.bookOverview.collections.model

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import voice.core.data.backup.BackupBookSelection
import voice.core.data.backup.ShelfBackupContribution
import voice.core.data.backup.ShelfBackupContributor
import voice.core.data.backup.ShelfBackupFolderConflict
import voice.core.data.backup.ShelfBackupRestore
import voice.core.logging.api.Logger

internal class ShelfCollectionsBackupContributor(private val store: ShelfCollectionsStore) : ShelfBackupContributor {

  private val json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
  }

  override val id: String = "shelfCollections"
  override val restoreAfterBooks: Boolean = true
  override val preservesEmptyBookScope: Boolean = true

  override fun hasRestorableContent(payload: JsonElement): Boolean {
    return runCatching {
      val backup = json.decodeFromJsonElement(ShelfCollectionsBackup.serializer(), payload)
      backup.collections.isNotEmpty() || backup.bookFolders.isNotEmpty()
    }.getOrDefault(false)
  }

  override suspend fun save(selection: BackupBookSelection): ShelfBackupContribution {
    return save(selection, emptySet())
  }

  override suspend fun save(
    selection: BackupBookSelection,
    bookIds: Set<String>,
  ): ShelfBackupContribution {
    val state = store.state.first()
    val selectedBookIds = bookIds.filter(selection::includes).distinct().sorted()
    val availableFolders = state.collections.associateBy { it.id }
    val bookFolders = selectedBookIds.map { bookId ->
      val folderId = state.bookFolders[bookId]?.takeIf(availableFolders::containsKey)
      ShelfBookFolderBackupEntry(bookId = bookId, folderId = folderId)
    }
    // Only folders that hold a backed up book: an empty folder restored on
    // another device is a twin of one the user already replaced, not a copy of
    // anything worth keeping.
    val backedUpFolderIds = bookFolders.mapNotNullTo(mutableSetOf()) { it.folderId }
    val folders = shelfTiles(state.collections, emptyList(), state.tileOrder).asSequence()
      .filterIsInstance<ShelfTile.Folder>()
      .map { it.folder }
      .filter { it.id in backedUpFolderIds }
      .map { ShelfCollectionBackupEntry(id = it.id, name = it.name, updatedAt = it.updatedAt) }
      .toList()
    val payload = ShelfCollectionsBackup(collections = folders, bookFolders = bookFolders)
    return ShelfBackupContribution(
      count = folders.size + bookFolders.size,
      payload = json.encodeToJsonElement(ShelfCollectionsBackup.serializer(), payload),
    )
  }

  override suspend fun restore(
    payload: JsonElement,
    selection: BackupBookSelection,
  ): ShelfBackupRestore = restore(payload, selection, emptyMap())

  override suspend fun restore(
    payload: JsonElement,
    selection: BackupBookSelection,
    bookIdMapping: Map<String, String>,
  ): ShelfBackupRestore = restore(payload, selection, bookIdMapping, emptyMap())

  override suspend fun restore(
    payload: JsonElement,
    selection: BackupBookSelection,
    bookIdMapping: Map<String, String>,
    folderMerges: Map<String, String>,
  ): ShelfBackupRestore {
    val backup = decode(payload) ?: return unreadable()
    val result = store.restoreBackup(backup, bookIdMapping, selection, folderMerges)
    return ShelfBackupRestore(
      restored = result.restored,
      total = backup.bookFolders.count { selection.includes(it.bookId) },
      warnings = result.warnings,
    )
  }

  override suspend fun restoreConflicts(
    payload: JsonElement,
    selection: BackupBookSelection,
    bookIdMapping: Map<String, String>,
  ): List<ShelfBackupFolderConflict> {
    val backup = decode(payload) ?: return emptyList()
    return store.restoreConflicts(backup, bookIdMapping, selection).map { conflict ->
      ShelfBackupFolderConflict(
        backupFolderId = conflict.backupFolderId,
        backupFolderName = conflict.backupFolderName,
        localFolderId = conflict.localFolderId,
        localFolderName = conflict.localFolderName,
        sharedBooks = conflict.sharedBooks,
        totalBooks = conflict.totalBooks,
      )
    }
  }

  private fun decode(payload: JsonElement): ShelfCollectionsBackup? {
    return try {
      json.decodeFromJsonElement(ShelfCollectionsBackup.serializer(), payload)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Logger.w(e, "Could not read shelf collections from the backup")
      null
    }
  }

  private fun unreadable(): ShelfBackupRestore = ShelfBackupRestore(restored = 0, total = 0, warnings = listOf(id))
}

@ContributesTo(AppScope::class)
public interface ShelfCollectionsBackupGraph {

  @Provides
  @IntoSet
  public fun shelfCollectionsBackupContributor(store: ShelfCollectionsStore): ShelfBackupContributor =
    ShelfCollectionsBackupContributor(store)
}
