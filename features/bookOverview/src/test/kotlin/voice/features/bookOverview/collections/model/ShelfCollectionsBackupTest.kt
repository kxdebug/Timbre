package voice.features.bookOverview.collections.model

import android.app.Application
import android.content.ContentResolver
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToJsonElement
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import voice.core.data.BookId
import voice.core.data.backup.BackupBookSelection
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class ShelfCollectionsBackupTest {

  @get:Rule
  val files = TemporaryFolder()

  @Test
  fun `backup records selected folders and explicitly records main shelf books`() = runTest {
    val store = store(files.newFolder())
    store.save(null, "Reading", null, false)
    store.save(null, "Empty folder", null, false)
    val (reading, empty) = store.state.first().collections
    store.moveAll(setOf(BookId("folder-book")), reading.id)
    store.moveAll(setOf(BookId("unselected")), empty.id)
    store.markCreateFolderHintShown()
    val contributor = ShelfCollectionsBackupContributor(store)

    val contribution = contributor.save(
      BackupBookSelection.Only(setOf("folder-book", "root-book", "outside-scope")),
      setOf("folder-book", "root-book"),
    )
    val backup = Json.decodeFromJsonElement(ShelfCollectionsBackup.serializer(), contribution.payload)

    assertEquals(listOf("folder-book", "root-book"), backup.bookFolders.map { it.bookId })
    assertEquals(listOf(reading.id), backup.collections.map { it.id })
    assertEquals(reading.id, backup.bookFolders.first().folderId)
    assertNull(backup.bookFolders.last().folderId)
    assertFalse(contribution.payload.toString().contains("createFolderHintShown"))
    assertFalse(contribution.payload.toString().contains("coverFileName"))
  }

  @Test
  fun `restore maps changed book ids merges same named folders and preserves unselected state`() = runTest {
    val root = files.newFolder()
    val store = store(root)
    store.save(null, "Reading", null, false)
    store.save(null, "Other", null, false)
    val (reading, other) = store.state.first().collections
    store.moveAll(setOf(BookId("local-book")), other.id)
    store.moveAll(setOf(BookId("local-root")), other.id)
    store.moveAll(setOf(BookId("keep")), other.id)
    store.markCreateFolderHintShown()
    val backup = ShelfCollectionsBackup(
      collections = listOf(
        ShelfCollectionBackupEntry("backup-reading", "reading"),
        ShelfCollectionBackupEntry("backup-empty", "Empty folder"),
      ),
      bookFolders = listOf(
        ShelfBookFolderBackupEntry("backup-book", "backup-reading"),
        ShelfBookFolderBackupEntry("backup-root", null),
        ShelfBookFolderBackupEntry("unselected-book", "backup-empty"),
      ),
    )
    val selected = setOf("backup-book", "backup-root")
    val selection = BackupBookSelection.Only(selected)
    val bookIdMapping = mapOf(
      "backup-book" to "local-book",
      "backup-root" to "local-root",
      "unselected-book" to "keep",
    )

    val result = store.restoreBackup(backup, bookIdMapping, selection)
    val expected = store.state.first()

    assertEquals(2, result.restored)
    assertTrue(result.warnings.isEmpty())
    assertEquals(listOf(reading, other), expected.collections)
    assertEquals(mapOf("local-book" to reading.id, "keep" to other.id), expected.bookFolders)
    assertTrue(expected.createFolderHintShown)
    assertEquals(expected, Json.decodeFromString<ShelfCollectionsState>(File(root, "datastore/shelfCollections.json").readText()))

    val repeated = store.restoreBackup(backup, bookIdMapping, selection)

    assertEquals(2, repeated.restored)
    assertEquals(expected, store.state.first())
  }

  @Test
  fun `full backup round trip restores the folders that hold books and book locations`() = runTest {
    val source = store(files.newFolder())
    source.save(null, "Reading", null, false)
    source.save(null, "Empty", null, false)
    val reading = source.state.first().collections.first()
    source.moveAll(setOf(BookId("online://book/A/1")), reading.id)
    val ids = setOf("online://book/A/1", "root")
    val contribution = ShelfCollectionsBackupContributor(source).save(BackupBookSelection.All, ids)
    val backup = Json.decodeFromJsonElement(ShelfCollectionsBackup.serializer(), contribution.payload)

    // An empty folder is not worth carrying: restored elsewhere it only comes
    // back as a twin of a folder the user already replaced.
    assertEquals(listOf("Reading"), backup.collections.map { it.name })

    val destination = store(files.newFolder())
    val result = ShelfCollectionsBackupContributor(destination).restore(
      contribution.payload,
      BackupBookSelection.All,
      ids.associateWith { it },
    )

    assertEquals(2, result.restored)
    assertTrue(result.warnings.isEmpty())
    val restored = destination.state.first()
    assertEquals(listOf("Reading"), restored.collections.map { it.name })
    assertEquals(reading.id, restored.collections.single().id)
    assertEquals(reading.id, restored.bookFolders["online://book/A/1"])
  }

  @Test
  fun `a rename made after the backup survives restoring it`() = runTest {
    val store = store(files.newFolder())
    store.save(null, "Old name", null, false)
    val folder = store.state.first().collections.single()
    store.moveAll(setOf(BookId("book")), folder.id)
    val contributor = ShelfCollectionsBackupContributor(store)
    val payload = contributor.save(BackupBookSelection.All, setOf("book")).payload

    store.save(folder.id, "New name", null, false)
    val afterRename = store.state.first().collections.single()

    assertTrue(contributor.restore(payload, BackupBookSelection.All, mapOf("book" to "book")).restored >= 0)

    val restored = store.state.first()
    assertEquals("New name", restored.collections.single().name)
    assertEquals(folder.id, restored.collections.single().id)
    assertEquals(afterRename.updatedAt, restored.collections.single().updatedAt)
    assertEquals(folder.id, restored.bookFolders["book"])
  }

  @Test
  fun `a backup renamed later still renames the local folder`() = runTest {
    val store = store(files.newFolder())
    store.save(null, "Old name", null, false)
    val folder = store.state.first().collections.single()
    store.moveAll(setOf(BookId("book")), folder.id)
    val payload = ContributorPayload(store, setOf("book"), name = "From backup", updatedAt = folder.updatedAt + 60_000)

    assertTrue(
      ShelfCollectionsBackupContributor(store).restore(payload, BackupBookSelection.All, mapOf("book" to "book")).restored >= 0,
    )

    assertEquals("From backup", store.state.first().collections.single().name)
  }

  @Test
  fun `a backup written before renames were tracked never renames the local folder`() = runTest {
    val store = store(files.newFolder())
    store.save(null, "Old name", null, false)
    val folder = store.state.first().collections.single()
    store.moveAll(setOf(BookId("book")), folder.id)
    // updatedAt = 0 is what a backup from an older build carries
    val payload = ContributorPayload(store, setOf("book"), name = "From old backup", updatedAt = 0)

    assertTrue(
      ShelfCollectionsBackupContributor(store).restore(payload, BackupBookSelection.All, mapOf("book" to "book")).restored >= 0,
    )

    assertEquals("Old name", store.state.first().collections.single().name)
  }

  /** Builds a payload whose folder entry carries a chosen name and timestamp. */
  private suspend fun ContributorPayload(
    store: ShelfCollectionsStore,
    bookIds: Set<String>,
    name: String,
    updatedAt: Long,
  ): kotlinx.serialization.json.JsonElement {
    val original = ShelfCollectionsBackupContributor(store).save(BackupBookSelection.All, bookIds).payload
    val json = Json { ignoreUnknownKeys = true }
    val backup = json.decodeFromJsonElement(ShelfCollectionsBackup.serializer(), original)
    val patched = backup.copy(collections = backup.collections.map { it.copy(name = name, updatedAt = updatedAt) })
    return json.encodeToJsonElement(ShelfCollectionsBackup.serializer(), patched)
  }

  @Test
  fun `missing books and invalid folder references preserve existing memberships`() = runTest {
    val store = store(files.newFolder())
    store.save(null, "Original", null, false)
    val original = store.state.first().collections.single()
    store.moveAll(listOf(BookId("local"), BookId("duplicate")), original.id)
    val backup = ShelfCollectionsBackup(
      collections = listOf(ShelfCollectionBackupEntry("invalid", "bad\nname")),
      bookFolders = listOf(
        ShelfBookFolderBackupEntry("missing", null),
        ShelfBookFolderBackupEntry("local", "invalid"),
        ShelfBookFolderBackupEntry("duplicate", null),
        ShelfBookFolderBackupEntry("duplicate", "invalid"),
      ),
    )
    val before = store.state.first()

    val result = store.restoreBackup(
      backup,
      mapOf("local" to "local", "duplicate" to "duplicate"),
      BackupBookSelection.All,
    )

    assertEquals(0, result.restored)
    assertTrue(result.warnings.isNotEmpty())
    assertEquals(before, store.state.first())
  }

  @Test
  fun `a folder recreated under a new id and name is reported as a conflict and can be merged`() = runTest {
    val store = store(files.newFolder())
    store.save(null, "New name", null, false)
    val local = store.state.first().collections.single()
    store.moveAll(listOf(BookId("a"), BookId("b"), BookId("c")), local.id)
    // The backup still knows the folder the user deleted and recreated.
    val backup = ShelfCollectionsBackup(
      collections = listOf(ShelfCollectionBackupEntry("old-id", "Old name")),
      bookFolders = listOf(
        ShelfBookFolderBackupEntry("a", "old-id"),
        ShelfBookFolderBackupEntry("b", "old-id"),
        ShelfBookFolderBackupEntry("c", "old-id"),
      ),
    )
    val mapping = mapOf("a" to "a", "b" to "b", "c" to "c")

    val conflicts = store.restoreConflicts(backup, mapping, BackupBookSelection.All)

    assertEquals(1, conflicts.size)
    assertEquals("old-id", conflicts.single().backupFolderId)
    assertEquals("Old name", conflicts.single().backupFolderName)
    assertEquals(local.id, conflicts.single().localFolderId)
    assertEquals("New name", conflicts.single().localFolderName)
    assertEquals(3, conflicts.single().sharedBooks)
    assertEquals(3, conflicts.single().totalBooks)
    // nothing was written by asking
    assertEquals(listOf("New name"), store.state.first().collections.map { it.name })

    val result = store.restoreBackup(backup, mapping, BackupBookSelection.All, mapOf("old-id" to local.id))

    assertEquals(3, result.restored)
    val merged = store.state.first()
    assertEquals(listOf("New name"), merged.collections.map { it.name })
    assertEquals(local.id, merged.collections.single().id)
    assertEquals(
      mapOf("a" to local.id, "b" to local.id, "c" to local.id),
      merged.bookFolders,
    )
  }

  @Test
  fun `an unmerged conflict folder still comes back as a new folder`() = runTest {
    val store = store(files.newFolder())
    store.save(null, "New name", null, false)
    val local = store.state.first().collections.single()
    store.moveAll(listOf(BookId("a"), BookId("b")), local.id)
    val backup = ShelfCollectionsBackup(
      collections = listOf(ShelfCollectionBackupEntry("old-id", "Old name")),
      bookFolders = listOf(
        ShelfBookFolderBackupEntry("a", "old-id"),
        ShelfBookFolderBackupEntry("b", "old-id"),
      ),
    )
    val mapping = mapOf("a" to "a", "b" to "b")

    val result = store.restoreBackup(backup, mapping, BackupBookSelection.All)

    assertEquals(2, result.restored)
    val restored = store.state.first()
    assertEquals(listOf("New name", "Old name"), restored.collections.map { it.name })
  }

  @Test
  fun `a folder whose books spread over several folders is not a conflict`() = runTest {
    val store = store(files.newFolder())
    store.save(null, "First", null, false)
    store.save(null, "Second", null, false)
    val (first, second) = store.state.first().collections
    store.moveAll(listOf(BookId("a"), BookId("b")), first.id)
    store.moveAll(listOf(BookId("c"), BookId("d")), second.id)
    val backup = ShelfCollectionsBackup(
      collections = listOf(ShelfCollectionBackupEntry("old-id", "Old name")),
      bookFolders = listOf(
        ShelfBookFolderBackupEntry("a", "old-id"),
        ShelfBookFolderBackupEntry("b", "old-id"),
        ShelfBookFolderBackupEntry("c", "old-id"),
        ShelfBookFolderBackupEntry("d", "old-id"),
      ),
    )

    val conflicts = store.restoreConflicts(
      backup,
      mapOf("a" to "a", "b" to "b", "c" to "c", "d" to "d"),
      BackupBookSelection.All,
    )

    assertTrue(conflicts.isEmpty())
  }

  @Test
  fun `a merge target that no longer exists falls back to a new folder`() = runTest {
    val store = store(files.newFolder())
    store.save(null, "New name", null, false)
    val local = store.state.first().collections.single()
    store.moveAll(listOf(BookId("a"), BookId("b")), local.id)
    val backup = ShelfCollectionsBackup(
      collections = listOf(ShelfCollectionBackupEntry("old-id", "Old name")),
      bookFolders = listOf(
        ShelfBookFolderBackupEntry("a", "old-id"),
        ShelfBookFolderBackupEntry("b", "old-id"),
      ),
    )
    val mapping = mapOf("a" to "a", "b" to "b")
    store.deleteAll(listOf(local.id))

    val result = store.restoreBackup(backup, mapping, BackupBookSelection.All, mapOf("old-id" to local.id))

    assertEquals(2, result.restored)
    assertEquals(listOf("Old name"), store.state.first().collections.map { it.name })
  }

  private fun store(root: java.io.File): ShelfCollectionsStore = ShelfCollectionsStore(
    mockk<Application> {
      every { filesDir } returns root
      every { contentResolver } returns mockk<ContentResolver>()
    },
  )
}
