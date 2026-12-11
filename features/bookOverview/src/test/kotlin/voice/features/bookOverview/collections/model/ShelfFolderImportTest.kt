package voice.features.bookOverview.collections.model

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.cash.turbine.test
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import voice.core.data.BookId
import java.io.File
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class ShelfFolderImportTest {
  @get:Rule
  val files = TemporaryFolder()

  @Test
  fun `import creates trimmed folder and all memberships in one state update`() = runTest {
    val root = files.newFolder()
    val store = store(root)
    val first = BookId("https://nas.example/dav/Book")
    val second = BookId("https://nas.example/dav/Chapter.mp3")

    store.state.test {
      assertEquals(ShelfCollectionsState(), awaitItem())
      store.importBooks("  History 中文  ", listOf(first, second, first))
      val imported = awaitItem()
      val folder = imported.collections.single()
      assertEquals("History 中文", folder.name)
      assertEquals(mapOf(first.value to folder.id, second.value to folder.id), imported.bookFolders)
      assertEquals(imported, persisted(root))
      expectNoEvents()
    }
  }

  @Test
  fun `source registration failure preserves original memberships in memory and on disk`() = runTest {
    val root = files.newFolder()
    val store = store(root)
    val selected = BookId("selected")
    store.importBooks("Original", listOf(selected, BookId("unselected")))
    val before = store.state.first()
    val bytes = File(root, "datastore/shelfCollections.json").readText()
    val registrationStarted = CompletableDeferred<Unit>()
    val finishRegistration = CompletableDeferred<Unit>()
    val failure = IOException("Source registration failed")

    store.state.test {
      assertEquals(before, awaitItem())
      val importing = async {
        assertFailsWith<IOException> {
          store.importBooks("Imported", listOf(selected, BookId("new"))) {
            registrationStarted.complete(Unit)
            finishRegistration.await()
            throw failure
          }
        }
      }

      try {
        registrationStarted.await()
        expectNoEvents()
        assertEquals(before, persisted(root))
        assertEquals(bytes, File(root, "datastore/shelfCollections.json").readText())
      } finally {
        finishRegistration.complete(Unit)
      }

      assertEquals(failure.message, importing.await().message)
      assertEquals(before, store.state.first())
      assertEquals(before, persisted(root))
      assertEquals(bytes, File(root, "datastore/shelfCollections.json").readText())
      expectNoEvents()
    }
  }

  @Test
  fun `source registration succeeds before publishing folder and memberships in one update`() = runTest {
    val root = files.newFolder()
    val store = store(root)
    val selected = BookId("selected")
    val added = BookId("new")
    store.importBooks("Original", listOf(selected, BookId("unselected")))
    val before = store.state.first()
    val original = before.collections.single()
    val registrationStarted = CompletableDeferred<Unit>()
    val finishRegistration = CompletableDeferred<Unit>()
    var registrations = 0

    store.state.test {
      assertEquals(before, awaitItem())
      val importing = async {
        store.importBooks("  Imported  ", listOf(selected, added, selected)) {
          registrations++
          registrationStarted.complete(Unit)
          finishRegistration.await()
        }
      }

      try {
        registrationStarted.await()
        expectNoEvents()
        assertEquals(before, persisted(root))
      } finally {
        finishRegistration.complete(Unit)
      }
      importing.await()

      assertEquals(1, registrations)
      val imported = awaitItem()
      val folder = imported.collections.last()
      assertEquals(listOf(original, folder), imported.collections)
      assertEquals("Imported", folder.name)
      assertEquals(
        mapOf(selected.value to folder.id, added.value to folder.id, "unselected" to original.id),
        imported.bookFolders,
      )
      assertEquals(imported, store.state.first())
      assertEquals(imported, persisted(root))
      expectNoEvents()
    }
  }

  @Test
  fun `cancellation before local commit never registers source or changes metadata`() = runTest {
    val root = files.newFolder()
    val store = store(root)
    val selected = BookId("selected")
    store.importBooks("Original", listOf(selected))
    val before = store.state.first()
    val bytes = File(root, "datastore/shelfCollections.json").readText()
    var registered = false

    store.state.test {
      assertEquals(before, awaitItem())
      val importing = launch {
        currentCoroutineContext().cancel()
        store.importBooks("Imported", listOf(selected)) { registered = true }
      }
      importing.join()

      assertTrue(importing.isCancelled)
      assertFalse(registered)
      assertEquals(before, store.state.first())
      assertEquals(bytes, File(root, "datastore/shelfCollections.json").readText())
      expectNoEvents()
    }
  }

  @Test
  fun `cancellation after source registration starts still commits metadata`() = runTest {
    val root = files.newFolder()
    val store = store(root)
    val selected = BookId("selected")
    store.importBooks("Original", listOf(selected))
    val before = store.state.first()
    val registrationStarted = CompletableDeferred<Unit>()
    val finishRegistration = CompletableDeferred<Unit>()
    var registered = false

    store.state.test {
      assertEquals(before, awaitItem())
      val importing = launch {
        store.importBooks("Imported", listOf(selected)) {
          registrationStarted.complete(Unit)
          finishRegistration.await()
          registered = true
        }
      }

      try {
        registrationStarted.await()
        importing.cancel()
        expectNoEvents()
        assertEquals(before, persisted(root))
      } finally {
        finishRegistration.complete(Unit)
      }
      importing.join()

      assertTrue(importing.isCancelled)
      assertTrue(registered)
      val imported = awaitItem()
      val folder = imported.collections.last()
      assertEquals("Imported", folder.name)
      assertEquals(mapOf(selected.value to folder.id), imported.bookFolders)
      assertEquals(imported, store.state.first())
      assertEquals(imported, persisted(root))
      expectNoEvents()
    }
  }

  @Test
  fun `case insensitive same name reuses original folder metadata and order`() = runTest {
    val store = store(files.newFolder())
    store.save(null, "Before", null, false)
    store.save(null, "History", null, false)
    store.save(null, "After", null, false)
    store.markCreateFolderHintShown()
    val before = store.state.first()
    val folder = before.collections[1]

    store.importBooks("  hISTORY  ", listOf(BookId("imported")))

    assertEquals(before.copy(bookFolders = mapOf("imported" to folder.id)), store.state.first())
  }

  @Test
  fun `import moves selected books while preserving other folder and shelf memberships`() = runTest {
    val store = store(files.newFolder())
    store.save(null, "Other", null, false)
    val other = store.state.first().collections.single()
    store.moveAll(listOf(BookId("selected"), BookId("unselected")), other.id)

    store.importBooks("Imported", listOf(BookId("selected"), BookId("new")))

    val after = store.state.first()
    val imported = after.collections.last()
    assertEquals(listOf(other, imported), after.collections)
    assertEquals("Imported", imported.name)
    assertEquals(
      mapOf("selected" to imported.id, "new" to imported.id, "unselected" to other.id),
      after.bookFolders,
    )
    assertEquals(null, after.bookFolders["main-shelf"])
  }

  @Test
  fun `repeated imports with duplicate ids are idempotent and persisted`() = runTest {
    val root = files.newFolder()
    val store = store(root)
    val books = listOf(BookId("first"), BookId("second"), BookId("first"))
    store.importBooks("History", books)
    val before = store.state.first()
    val bytes = File(root, "datastore/shelfCollections.json").readText()

    repeat(3) { store.importBooks(" HISTORY ", books.reversed()) }

    assertEquals(before, store.state.first())
    assertEquals(before, persisted(root))
    assertEquals(bytes, File(root, "datastore/shelfCollections.json").readText())
  }

  @Test
  fun `concurrent same name imports create one folder and preserve every membership`() = runTest {
    val store = store(files.newFolder())
    coroutineScope {
      (0 until 12).map { index ->
        async {
          store.importBooks(if (index % 2 == 0) "History" else " history ", listOf(BookId("book-$index")))
        }
      }.awaitAll()
    }

    val after = store.state.first()
    val folder = after.collections.single()
    assertEquals((0 until 12).associate { "book-$it" to folder.id }, after.bookFolders)
  }

  @Test
  fun `invalid names never change folder metadata memberships or persisted data`() = runTest {
    val root = files.newFolder()
    val store = store(root)
    store.importBooks("Existing", listOf(BookId("existing")))
    val before = store.state.first()
    val bytes = File(root, "datastore/shelfCollections.json").readText()
    val invalidNames = listOf(
      "", "   ", "x".repeat(61), "New\nName", "New\rName", "New\tName", "New\u0000Name",
      "New\u007fName", "New\u0085Name", "New\u2028Name", "New\u2029Name", "\nExisting",
    )

    for (name in invalidNames) {
      assertFailsWith<IllegalArgumentException> {
        store.importBooks(name, listOf(BookId("existing"), BookId("new")))
      }
      assertEquals(before, store.state.first())
      assertEquals(bytes, File(root, "datastore/shelfCollections.json").readText())
    }
  }

  private fun persisted(root: File): ShelfCollectionsState = Json.decodeFromString(File(root, "datastore/shelfCollections.json").readText())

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
