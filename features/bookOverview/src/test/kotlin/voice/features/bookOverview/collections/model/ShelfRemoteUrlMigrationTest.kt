package voice.features.bookOverview.collections.model

import android.app.Application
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
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

@RunWith(AndroidJUnit4::class)
class ShelfRemoteUrlMigrationTest {
  @get:Rule
  val files = TemporaryFolder()

  @Test
  fun `migration changes only the exact remote root and its children and preserves shelf metadata`() = runTest {
    val root = files.newFolder()
    val untouched = mapOf(
      "${OLD}ish/book" to "history",
      "http://nas.example.test/dav/book" to "reading",
      "https://nas.example.test.other/dav/book" to "history",
      "https://else.example.test/dav/book" to "reading",
      "content://books/local" to "reading",
      "cloud://account/book" to "history",
    )
    val before = ShelfCollectionsState(
      collections = listOf(
        ShelfCollection("history", "History", "history.jpg", 12L),
        ShelfCollection("reading", "Reading", "reading.jpg", 34L),
      ),
      bookFolders = untouched + mapOf(OLD to "history", "$OLD/Series/Book" to "reading"),
      createFolderHintShown = true,
      tileOrder = listOf("reading", "cloud:account", "history"),
      cloudCovers = mapOf("cloud:account" to "cloud-cover.jpg"),
    )
    val store = store(root, before)

    store.migrateRemoteUrls(" $OLD/ ", "$NEW///")

    val expected = before.copy(bookFolders = untouched + mapOf(NEW to "history", "$NEW/Series/Book" to "reading"))
    assertEquals(expected, store.state.first())
    assertEquals(expected, persisted(root))
  }

  @Test
  fun `a valid destination membership wins and retry does not change the committed state`() = runTest {
    val root = files.newFolder()
    val before = ShelfCollectionsState(
      collections = listOf(ShelfCollection("history", "History"), ShelfCollection("reading", "Reading")),
      bookFolders = mapOf("$OLD/book" to "history", "$NEW/book" to "reading", "$OLD/second" to "history"),
    )
    val store = store(root, before)

    store.migrateRemoteUrls(OLD, NEW)

    val expected = before.copy(bookFolders = mapOf("$NEW/book" to "reading", "$NEW/second" to "history"))
    assertEquals(expected, store.state.first())
    assertEquals(expected, persisted(root))
    val firstWrite = File(root, "datastore/shelfCollections.json").readText()
    store.migrateRemoteUrls(OLD, NEW)
    assertEquals(expected, store.state.first())
    assertEquals(firstWrite, File(root, "datastore/shelfCollections.json").readText())
  }

  @Test
  fun `a dangling destination inherits the source folder`() = runTest {
    val root = files.newFolder()
    val before = ShelfCollectionsState(
      collections = listOf(ShelfCollection("history", "History")),
      bookFolders = mapOf("$OLD/book" to "history", "$NEW/book" to "deleted-folder"),
    )
    val store = store(root, before)

    store.migrateRemoteUrls(OLD, NEW)

    val expected = before.copy(bookFolders = mapOf("$NEW/book" to "history"))
    assertEquals(expected, store.state.first())
    assertEquals(expected, persisted(root))
  }

  @Test
  fun `saving the same normalized prefix leaves all memberships unchanged`() = runTest {
    val root = files.newFolder()
    val before = ShelfCollectionsState(
      collections = listOf(ShelfCollection("history", "History")),
      bookFolders = mapOf("$OLD/book" to "history"),
    )
    val store = store(root, before)
    val bytes = File(root, "datastore/shelfCollections.json").readText()

    store.migrateRemoteUrls(" $OLD/ ", OLD)

    assertEquals(before, store.state.first())
    assertEquals(bytes, File(root, "datastore/shelfCollections.json").readText())
  }

  @Test
  fun `a remote root with no members leaves unrelated state unchanged`() = runTest {
    val root = files.newFolder()
    val before = ShelfCollectionsState(
      collections = listOf(ShelfCollection("reading", "Reading")),
      bookFolders = mapOf("$NEW/book" to "reading"),
      tileOrder = listOf("reading"),
    )
    val store = store(root, before)
    val bytes = File(root, "datastore/shelfCollections.json").readText()

    store.migrateRemoteUrls(OLD, NEW)

    assertEquals(before, store.state.first())
    assertEquals(bytes, File(root, "datastore/shelfCollections.json").readText())
  }

  @Test
  fun `overlapping roots reject both directions without writing membership state`() = runTest {
    val root = files.newFolder()
    val before = ShelfCollectionsState(
      collections = listOf(ShelfCollection("history", "History")),
      bookFolders = mapOf("$OLD/book" to "history"),
    )
    val store = store(root, before)
    val bytes = File(root, "datastore/shelfCollections.json").readText()

    assertFailsWith<IllegalArgumentException> { store.migrateRemoteUrls(OLD, "$OLD/moved/") }
    assertFailsWith<IllegalArgumentException> { store.migrateRemoteUrls("$OLD/moved", "$OLD/") }

    assertEquals(before, store.state.first())
    assertEquals(bytes, File(root, "datastore/shelfCollections.json").readText())
  }

  @Test
  fun `adjacent root names are not mistaken for an ancestor boundary`() = runTest {
    val root = files.newFolder()
    val before = ShelfCollectionsState(
      collections = listOf(ShelfCollection("history", "History")),
      bookFolders = mapOf("$OLD/book" to "history"),
    )
    val store = store(root, before)

    store.migrateRemoteUrls(OLD, "${OLD}2")

    val expected = before.copy(bookFolders = mapOf("${OLD}2/book" to "history"))
    assertEquals(expected, store.state.first())
    assertEquals(expected, persisted(root))
    store.migrateRemoteUrls(OLD, "${OLD}2")
    assertEquals(expected, store.state.first())
  }

  @Test
  fun `non HTTP roots are rejected before changing persisted memberships`() = runTest {
    val root = files.newFolder()
    val before = ShelfCollectionsState(
      collections = listOf(ShelfCollection("history", "History")),
      bookFolders = mapOf("$OLD/book" to "history"),
    )
    val store = store(root, before)

    for (invalid in listOf("", "file:///dav", "cloud://account/dav", "ftp://nas/dav")) {
      assertFailsWith<IllegalArgumentException> { store.migrateRemoteUrls(invalid, NEW) }
      assertFailsWith<IllegalArgumentException> { store.migrateRemoteUrls(OLD, invalid) }
    }

    assertEquals(before, store.state.first())
    assertEquals(before, persisted(root))
  }

  private fun store(
    root: File,
    initial: ShelfCollectionsState,
  ): ShelfCollectionsStore {
    val file = File(root, "datastore/shelfCollections.json")
    check(checkNotNull(file.parentFile).mkdirs())
    file.writeText(Json.encodeToString(ShelfCollectionsState.serializer(), initial))
    val resolver = ApplicationProvider.getApplicationContext<Application>().contentResolver
    return ShelfCollectionsStore(
      mockk<Application> {
        every { filesDir } returns root
        every { contentResolver } returns resolver
      },
    )
  }

  private fun persisted(root: File): ShelfCollectionsState = Json.decodeFromString(
    ShelfCollectionsState.serializer(),
    File(root, "datastore/shelfCollections.json").readText(),
  )

  private companion object {
    const val OLD = "https://nas.example.test/dav"
    const val NEW = "https://moved.example.test/library"
  }
}
