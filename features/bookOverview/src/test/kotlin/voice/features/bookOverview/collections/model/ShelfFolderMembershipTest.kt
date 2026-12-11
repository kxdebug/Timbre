package voice.features.bookOverview.collections.model

import android.app.Application
import android.content.ContentResolver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import voice.core.data.BookId
import voice.core.data.backup.BackupBookSelection
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@RunWith(AndroidJUnit4::class)
class ShelfFolderMembershipTest {
  @get:Rule
  val files = TemporaryFolder()

  @Test
  fun `a book added again after it was forgotten lands on the main shelf`() = runTest {
    val root = files.newFolder()
    val store = store(root)
    val book = BookId("https://nas.example/dav/Book")

    store.importBooks("History", listOf(book))
    val history = store.state.first().collections.single()
    assertEquals(history.id, store.state.first().folderId(book))

    store.forgetBooks(listOf(book))

    val after = store.state.first()
    assertNull(after.folderId(book))
    assertEquals(listOf("History"), after.collections.map { it.name })
    assertEquals(after, persisted(root))

    // the same book added again must not return to the folder it used to be in
    store.importBooks("Reading", listOf(book))
    val reading = store.state.first().collections.single { it.name == "Reading" }
    assertEquals(reading.id, store.state.first().folderId(book))
    assertEquals(0, store.state.first().bookCounts(listOf(mapOf(book to Unit)))[history.id] ?: 0)
  }

  @Test
  fun `forgetting drops only the given books and keeps the other folders`() = runTest {
    val root = files.newFolder()
    val store = store(root)
    val first = BookId("first")
    val second = BookId("second")
    store.save(null, "One", null, false)
    store.save(null, "Two", null, false)
    val collections = store.state.first().collections
    store.moveAll(listOf(first), collections[0].id)
    store.moveAll(listOf(second), collections[1].id)

    store.forgetBooks(listOf(first, BookId("never filed")))

    assertEquals(mapOf(second.value to collections[1].id), store.state.first().bookFolders)
    assertEquals(store.state.first(), persisted(root))
  }

  @Test
  fun `forgetting books that are not filed writes nothing`() = runTest {
    val root = files.newFolder()
    val store = store(root)
    store.save(null, "History", null, false)
    val before = store.state.first()
    val bytes = File(root, "datastore/shelfCollections.json").readText()

    store.forgetBooks(listOf(BookId("never filed")))
    store.forgetBooks(emptyList())

    assertEquals(before, store.state.first())
    assertEquals(bytes, File(root, "datastore/shelfCollections.json").readText())
  }

  @Test
  fun `restore drops memberships of folders that no longer exist`() = runTest {
    val root = files.newFolder()
    File(root, "datastore").mkdirs()
    // what an older version left behind: a membership to a folder that is gone
    File(root, "datastore/shelfCollections.json").writeText(
      """{"collections":[],"bookFolders":{"ghost-book":"ghost-folder"}}""",
    )
    val store = store(root)
    val backup = ShelfCollectionsBackup(
      collections = listOf(ShelfCollectionBackupEntry("kept", "Kept")),
      bookFolders = listOf(ShelfBookFolderBackupEntry("restored", "kept")),
    )

    val result = store.restoreBackup(backup, mapOf("restored" to "restored"), BackupBookSelection.All)

    assertEquals(1, result.restored)
    val after = store.state.first()
    assertEquals(listOf("Kept"), after.collections.map { it.name })
    assertEquals(mapOf("restored" to "kept"), after.bookFolders)
  }

  private fun persisted(root: File): ShelfCollectionsState = Json.decodeFromString(
    File(root, "datastore/shelfCollections.json").readText(),
  )

  private fun store(root: File): ShelfCollectionsStore {
    val resolver = ApplicationProvider.getApplicationContext<Application>().contentResolver
    return ShelfCollectionsStore(
      mockk<Application> {
        every { filesDir } returns root
        every { contentResolver } returns resolver
      },
    )
  }
}
