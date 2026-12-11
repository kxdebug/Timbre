package voice.features.bookOverview.collections.model

import android.app.Application
import android.net.Uri
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import voice.core.data.BookId
import voice.core.data.backup.BackupBookSelection
import voice.core.data.folders.ShelfFolderImporter
import voice.core.logging.api.Logger
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

@Inject
@ContributesBinding(AppScope::class)
@SingleIn(AppScope::class)
class ShelfCollectionsStore(application: Application) : ShelfFolderImporter {

  private val dataStore = DataStoreFactory.create(
    serializer = ShelfCollectionsSerializer,
    // A shelf whose folder file cannot be read must not take the books with it:
    // the folders start empty instead of the whole shelf staying unreachable.
    corruptionHandler = ReplaceFileCorruptionHandler {
      Logger.w("Shelf collections were unreadable and were reset")
      ShelfCollectionsState()
    },
  ) {
    File(application.filesDir, "datastore/shelfCollections.json")
  }
  private val covers = ShelfCollectionCovers(application)
  private val editMutex = Mutex()

  val state: Flow<ShelfCollectionsState> = dataStore.data

  override suspend fun importBooks(
    folderName: String,
    bookIds: Collection<BookId>,
    registerSource: suspend () -> Unit,
  ) {
    require(isValidShelfCollectionName(folderName)) { "Invalid collection name" }
    val name = folderName.trim()
    val ids = bookIds.mapTo(linkedSetOf()) { it.value }
    editMutex.withLock {
      currentCoroutineContext().ensureActive()
      val newFolderId = UUID.randomUUID().toString()
      // The source has to be registered before the folder is published, but it
      // must not run inside the update: that would hold the store's write lock
      // for the whole remote call and repeat the side effect when the write is
      // retried. Once it started, a caller cancellation must not skip the
      // metadata commit, otherwise the source is registered while its folder is
      // missing and every book of it lands on the main shelf.
      withContext(NonCancellable) {
        registerSource()
        val _ = dataStore.updateData { current ->
          // resolved again: a concurrent import of the same folder may have
          // published it while the source was registering
          val existing = current.collections.firstOrNull { isSameShelfCollectionName(it.name, name) }
          val folder = existing ?: ShelfCollection(newFolderId, name, updatedAt = System.currentTimeMillis())
          current.copy(
            collections = if (existing == null) current.collections + folder else current.collections,
            bookFolders = current.bookFolders + ids.associateWith { folder.id },
          )
        }
      }
    }
  }

  /**
   * Drops the folder of books that left the shelf. A book keeps its id across
   * removal and re-adding, so a stale membership would put it back into the
   * folder it used to be in instead of the main shelf.
   */
  override suspend fun forgetBooks(bookIds: Collection<BookId>) {
    if (bookIds.isEmpty()) return
    val ids = bookIds.mapTo(mutableSetOf()) { it.value }
    editMutex.withLock {
      withContext(NonCancellable) {
        val _ = dataStore.updateData { current ->
          if (current.bookFolders.keys.none { it in ids }) {
            current
          } else {
            current.copy(bookFolders = current.bookFolders - ids)
          }
        }
      }
    }
  }

  override suspend fun migrateRemoteUrls(
    oldPrefix: String,
    newPrefix: String,
  ) {
    val old = oldPrefix.trim().trimEnd('/')
    val new = newPrefix.trim().trimEnd('/')
    require(listOf(old, new).all { it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true) }) {
      "Remote URL migration requires http(s) prefixes"
    }
    if (old == new) return
    require(!old.startsWith("$new/") && !new.startsWith("$old/")) {
      "Remote URL migration requires non-overlapping roots"
    }
    editMutex.withLock {
      withContext(NonCancellable) {
        val _ = dataStore.updateData { current ->
          val moving = current.bookFolders.filterKeys { it == old || it.startsWith("$old/") }
          if (moving.isEmpty()) {
            current
          } else {
            val folderIds = current.collections.mapTo(mutableSetOf()) { it.id }
            val memberships = current.bookFolders.toMutableMap()
            moving.keys.forEach { val _ = memberships.remove(it) }
            moving.forEach { (bookId, folderId) ->
              val target = new + bookId.removePrefix(old)
              memberships[target] = current.bookFolders[target]?.takeIf { it in folderIds } ?: folderId
            }
            current.copy(bookFolders = memberships)
          }
        }
      }
    }
  }

  suspend fun markCreateFolderHintShown() {
    val _ = dataStore.updateData { current ->
      if (current.createFolderHintShown) current else current.copy(createFolderHintShown = true)
    }
  }

  internal suspend fun restoreBackup(
    backup: ShelfCollectionsBackup,
    bookIdMapping: Map<String, String>,
    selection: BackupBookSelection,
    merges: Map<String, String> = emptyMap(),
  ): ShelfCollectionsBackupResult = editMutex.withLock {
    val current = dataStore.data.first()
    val plan = mergeShelfCollectionsBackup(current, backup, bookIdMapping, selection, merges)
    val _ = dataStore.updateData { latest ->
      mergeShelfCollectionsBackup(latest, backup, bookIdMapping, selection, merges).state
    }
    plan.result
  }

  /**
   * The folders a restore would bring back as twins of a folder this device
   * already has, without writing anything.
   */
  internal suspend fun restoreConflicts(
    backup: ShelfCollectionsBackup,
    bookIdMapping: Map<String, String>,
    selection: BackupBookSelection,
  ): List<ShelfFolderConflict> = editMutex.withLock {
    mergeShelfCollectionsBackup(dataStore.data.first(), backup, bookIdMapping, selection).conflicts
  }

  fun coverFile(folder: ShelfCollection): File? = covers.file(folder.coverFileName)

  /** Cover file of a cloud directory tile, by its stored file name. */
  fun cloudCoverFile(name: String?): File? = covers.file(name)

  suspend fun save(
    id: String?,
    name: String,
    newCover: Uri?,
    resetCover: Boolean,
  ) {
    require(isValidShelfCollectionName(name)) { "Invalid collection name" }
    val trimmed = name.trim()
    require(newCover == null || !resetCover) { "Cannot replace and reset a cover at the same time" }

    withContext(Dispatchers.IO) {
      editMutex.withLock {
        val current = dataStore.data.first()
        val previous = id?.let { current.requireCollection(it) }
        require(current.collections.none { it.id != id && isSameShelfCollectionName(it.name, trimmed) }) {
          "A collection with this name already exists"
        }

        val copied = newCover?.let { covers.copy(it) }
        var committed = false
        try {
          currentCoroutineContext().ensureActive()
          val coverName = if (resetCover) null else copied?.name ?: previous?.coverFileName
          // Only a new folder or a rename marks the folder as changed; editing the
          // cover must not make an old backup look stale.
          val renamed = previous == null || !isSameShelfCollectionName(previous.name, trimmed)
          val collection = ShelfCollection(
            id = id ?: UUID.randomUUID().toString(),
            name = trimmed,
            coverFileName = coverName,
            updatedAt = if (renamed) System.currentTimeMillis() else previous.updatedAt,
          )
          val collections = if (previous == null) {
            current.collections + collection
          } else {
            current.collections.map { if (it.id == id) collection else it }
          }

          // A canceled caller must not delete a cover after DataStore has committed its reference.
          withContext(NonCancellable) {
            val _ = dataStore.updateData { it.copy(collections = collections) }
            committed = true
            if (previous?.coverFileName != coverName) covers.delete(previous?.coverFileName)
          }
        } finally {
          if (!committed) covers.delete(copied?.name)
        }
      }
    }
  }

  /** Applies a manual folder order; folders missing from [order] keep their relative order at the end. */
  suspend fun reorder(order: List<String>) {
    if (order.isEmpty()) return
    editMutex.withLock {
      val _ = dataStore.updateData { current ->
        val byId = current.collections.associateBy { it.id }
        val requested = order.mapNotNull(byId::get).distinct()
        val rest = current.collections.filterNot { it in requested }
        val reordered = requested + rest
        if (reordered == current.collections) current else current.copy(collections = reordered)
      }
    }
  }

  /**
   * Applies the order of the whole shelf row: folder ids and cloud directory
   * keys in one list. Keys the row no longer holds are dropped, so a removed
   * tile never comes back as a phantom position.
   */
  suspend fun reorderTiles(
    order: List<String>,
    knownKeys: Set<String>,
  ) {
    if (order.isEmpty()) return
    editMutex.withLock {
      val _ = dataStore.updateData { current ->
        val next = order.filter { it in knownKeys }.distinct()
        if (next == current.tileOrder) current else current.copy(tileOrder = next)
      }
    }
  }

  /**
   * Stores or clears the cover of a cloud directory tile. The name of a cloud
   * directory belongs to the drive, so only its cover can be changed here.
   */
  suspend fun saveCloudCover(
    key: String,
    newCover: Uri?,
    resetCover: Boolean,
  ) {
    require(key.isNotBlank()) { "Invalid cloud directory key" }
    require(newCover == null || !resetCover) { "Cannot replace and reset a cover at the same time" }
    withContext(Dispatchers.IO) {
      editMutex.withLock {
        val current = dataStore.data.first()
        val previous = current.cloudCovers[key]
        val copied = newCover?.let { covers.copy(it) }
        var committed = false
        try {
          currentCoroutineContext().ensureActive()
          val coverName = if (resetCover) null else copied?.name ?: previous
          withContext(NonCancellable) {
            val _ = dataStore.updateData { state ->
              state.copy(
                cloudCovers = if (coverName == null) state.cloudCovers - key else state.cloudCovers + (key to coverName),
              )
            }
            committed = true
            if (previous != coverName) covers.delete(previous)
          }
        } finally {
          if (!committed) covers.delete(copied?.name)
        }
      }
    }
  }

  /** Releases the covers of cloud directories that left the shelf row. */
  suspend fun forgetCloudCovers(keys: Collection<String>) {
    if (keys.isEmpty()) return
    val selected = keys.toSet()
    withContext(Dispatchers.IO) {
      editMutex.withLock {
        val current = dataStore.data.first()
        val previous = selected.mapNotNull { current.cloudCovers[it] }
        if (previous.isEmpty()) return@withLock
        currentCoroutineContext().ensureActive()
        withContext(NonCancellable) {
          val _ = dataStore.updateData { state -> state.copy(cloudCovers = state.cloudCovers - selected) }
          previous.forEach { covers.delete(it) }
        }
      }
    }
  }

  /**
   * Dissolves [sourceIds] into [targetId]: their books join the target and the
   * source folders go away with their covers, in one write.
   */
  suspend fun merge(
    sourceIds: Collection<String>,
    targetId: String,
  ) {
    val dissolving = sourceIds.filterTo(mutableSetOf()) { it != targetId }
    if (dissolving.isEmpty()) return
    withContext(Dispatchers.IO) {
      editMutex.withLock {
        val current = dataStore.data.first()
        val target = current.requireCollection(targetId)
        val sources = dissolving.map { current.requireCollection(it) }
        currentCoroutineContext().ensureActive()
        withContext(NonCancellable) {
          val _ = dataStore.updateData { latest ->
            latest.copy(
              collections = latest.collections.filterNot { it.id in dissolving },
              bookFolders = latest.bookFolders.mapValues { (_, folderId) ->
                if (folderId in dissolving) target.id else folderId
              },
            )
          }
          sources.forEach { covers.delete(it.coverFileName) }
        }
      }
    }
  }

  suspend fun deleteAll(ids: Collection<String>) {
    if (ids.isEmpty()) return
    val selectedIds = ids.toSet()
    withContext(Dispatchers.IO) {
      editMutex.withLock {
        val current = dataStore.data.first()
        val previous = selectedIds.map { current.requireCollection(it) }
        currentCoroutineContext().ensureActive()
        withContext(NonCancellable) {
          val _ = dataStore.updateData { latest ->
            latest.copy(
              collections = latest.collections.filterNot { it.id in selectedIds },
              bookFolders = latest.bookFolders.filterValues { it !in selectedIds },
            )
          }
          previous.forEach { covers.delete(it.coverFileName) }
        }
      }
    }
  }

  suspend fun moveAll(
    bookIds: Collection<BookId>,
    folderId: String?,
  ) {
    if (bookIds.isEmpty()) return
    val ids = bookIds.mapTo(mutableSetOf()) { it.value }
    editMutex.withLock {
      val _ = dataStore.updateData { current ->
        require(folderId == null || current.collections.any { it.id == folderId }) { "Collection no longer exists" }
        val bookFolders = if (folderId == null) {
          current.bookFolders - ids
        } else {
          current.bookFolders + ids.associateWith { folderId }
        }
        current.copy(bookFolders = bookFolders)
      }
    }
  }

  private fun ShelfCollectionsState.requireCollection(id: String): ShelfCollection =
    requireNotNull(collections.firstOrNull { it.id == id }) { "Collection no longer exists" }
}

private data class ShelfCollectionsBackupMergePlan(
  val state: ShelfCollectionsState,
  val result: ShelfCollectionsBackupResult,
  val conflicts: List<ShelfFolderConflict> = emptyList(),
)

/**
 * [merges] maps a backup folder id to the local folder id its books go into
 * instead of recreating it; a folder the user did not decide on keeps coming
 * back as a new one.
 */
private fun mergeShelfCollectionsBackup(
  current: ShelfCollectionsState,
  backup: ShelfCollectionsBackup,
  bookIdMapping: Map<String, String>,
  selection: BackupBookSelection,
  merges: Map<String, String> = emptyMap(),
): ShelfCollectionsBackupMergePlan {
  val warnings = mutableListOf<String>()
  val selectedMemberships = backup.bookFolders.filter { selection.includes(it.bookId) }
  val requiredFolderIds = if (selection == BackupBookSelection.All) {
    backup.collections.mapTo(mutableSetOf()) { it.id }
  } else {
    selectedMemberships.mapNotNullTo(mutableSetOf()) { it.folderId }
  }
  // Folders the selected books actually live in; a folder outside this set has
  // nothing to restore and is not recreated.
  val foldersWithBooks = selectedMemberships.mapNotNullTo(mutableSetOf()) { it.folderId }
  val collections = current.collections.toMutableList()
  val folderIdMapping = mutableMapOf<String, String>()
  val conflicts = mutableListOf<ShelfFolderConflict>()
  val seenIds = mutableSetOf<String>()

  for (folder in backup.collections.filter { it.id in requiredFolderIds }) {
    val name = folder.name.trim()
    if (folder.id.isBlank() || folder.id.length > 256 || !isValidShelfCollectionName(folder.name)) {
      warnings += folder.name.ifBlank { "folder" }
      continue
    }
    if (!seenIds.add(folder.id)) {
      warnings += folder.name
      continue
    }

    val sameIdIndex = collections.indexOfFirst { it.id == folder.id }
    val nameConflict = collections.firstOrNull { it.id != folder.id && isSameShelfCollectionName(it.name, name) }
    if (sameIdIndex >= 0) {
      val existing = collections[sameIdIndex]
      // The same folder on both sides. Its books are merged, but the name stays
      // with whichever side renamed it last: a backup taken before a local
      // rename must not undo it.
      val backupRenamedLater = folder.updatedAt > existing.updatedAt
      if (nameConflict == null && backupRenamedLater) {
        collections[sameIdIndex] = existing.copy(name = name, updatedAt = folder.updatedAt)
      } else if (nameConflict != null) {
        warnings += folder.name
      }
      folderIdMapping[folder.id] = existing.id
    } else if (nameConflict != null) {
      folderIdMapping[folder.id] = nameConflict.id
    } else if (folder.id in foldersWithBooks) {
      // Neither the id nor the name is known here, so this folder would come
      // back as a twin. When its books already sit together in one local
      // folder, the user is asked before that happens.
      val mergedInto = merges[folder.id]?.takeIf { target -> collections.any { it.id == target } }
      if (mergedInto != null) {
        folderIdMapping[folder.id] = mergedInto
      } else {
        folderOverlap(current, selectedMemberships, bookIdMapping, folder.id)?.let { overlap ->
          conflicts += ShelfFolderConflict(
            backupFolderId = folder.id,
            backupFolderName = name,
            localFolderId = overlap.localFolderId,
            localFolderName = collections.first { it.id == overlap.localFolderId }.name,
            sharedBooks = overlap.sharedBooks,
            totalBooks = overlap.totalBooks,
          )
        }
        collections += ShelfCollection(folder.id, name, updatedAt = folder.updatedAt)
        folderIdMapping[folder.id] = folder.id
      }
    }
    // A folder the backup holds no selected book for is not recreated: an empty
    // folder would only come back as a twin of one the user already replaced.
  }

  val duplicateBooks = selectedMemberships.groupingBy { it.bookId }.eachCount()
    .filterValues { it > 1 }.keys
  // A restored folder keeps its id, so a membership that outlived its folder
  // would come back to life and pull books that were deleted long ago into it.
  // Dropping the dangling ones also cleans up what earlier versions left behind.
  val liveFolderIds = collections.mapTo(mutableSetOf()) { it.id }
  val memberships = current.bookFolders.filterValues { it in liveFolderIds }.toMutableMap()
  var restored = 0
  val seenBooks = mutableSetOf<String>()
  for (membership in selectedMemberships) {
    if (membership.bookId in duplicateBooks || !seenBooks.add(membership.bookId)) {
      warnings += membership.bookId
      continue
    }
    val localBookId = bookIdMapping[membership.bookId]
    if (localBookId == null) {
      warnings += membership.bookId
      continue
    }
    val backupFolderId = membership.folderId
    if (backupFolderId == null) {
      memberships.remove(localBookId)
      restored++
      continue
    }
    val localFolderId = folderIdMapping[backupFolderId]
    if (localFolderId == null) {
      warnings += membership.bookId
      continue
    }
    memberships[localBookId] = localFolderId
    restored++
  }

  return ShelfCollectionsBackupMergePlan(
    state = current.copy(collections = collections, bookFolders = memberships),
    result = ShelfCollectionsBackupResult(restored, warnings.distinct()),
    conflicts = conflicts,
  )
}

private data class ShelfFolderOverlap(
  val localFolderId: String,
  val sharedBooks: Int,
  val totalBooks: Int,
)

/**
 * The local folder most of [backupFolderId]'s books already live in, when they
 * live in one at all. Only a clear majority counts: a folder whose books were
 * spread over several folders after the backup is not a renamed copy of any one
 * of them, and asking about it would be noise.
 */
private fun folderOverlap(
  current: ShelfCollectionsState,
  memberships: List<ShelfBookFolderBackupEntry>,
  bookIdMapping: Map<String, String>,
  backupFolderId: String,
): ShelfFolderOverlap? {
  val localFolderIds = current.bookFolders
  val books = memberships.filter { it.folderId == backupFolderId }
    .mapNotNull { bookIdMapping[it.bookId] }
    .distinct()
  if (books.isEmpty()) return null
  val perFolder = books.mapNotNull { localFolderIds[it] }
    .groupingBy { it }
    .eachCount()
  val (localFolderId, shared) = perFolder.maxByOrNull { it.value } ?: return null
  if (shared * 2 <= books.size) return null
  if (current.collections.none { it.id == localFolderId }) return null
  return ShelfFolderOverlap(localFolderId, shared, books.size)
}

@OptIn(ExperimentalSerializationApi::class)
private object ShelfCollectionsSerializer : Serializer<ShelfCollectionsState> {
  private val json = Json { ignoreUnknownKeys = true }
  override val defaultValue = ShelfCollectionsState()

  override suspend fun readFrom(input: InputStream): ShelfCollectionsState {
    return try {
      json.decodeFromStream<ShelfCollectionsState>(input)
    } catch (e: SerializationException) {
      throw CorruptionException("Could not read shelf collections", e)
    }
  }

  override suspend fun writeTo(
    t: ShelfCollectionsState,
    output: OutputStream,
  ) {
    json.encodeToStream(t, output)
  }
}
