package voice.features.bookOverview.collections.model

import android.app.Application
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.cash.turbine.test
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import voice.core.data.BookId
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class ShelfCollectionsBatchDeleteTest {
  @get:Rule
  val files = TemporaryFolder()

  @Test
  fun `delete all removes distinct selections in one update and preserves other folders audio and source covers`() = runTest {
    val root = files.newFolder()
    val source = coverSource()
    val sourceBytes = source.readBytes()
    val audio = files.newFile("book.mp3").apply { writeText("untouched audio") }
    val selectedBook = BookId(Uri.fromFile(audio).toString())
    val store = store(root)
    for (name in listOf("First", "Keep first", "Second", "Keep second")) {
      store.save(null, name, Uri.fromFile(source), false)
    }
    store.markCreateFolderHintShown()
    val (first, keptFirst, second, keptSecond) = store.state.first().collections
    store.moveAll(setOf(selectedBook), first.id)
    store.moveAll(setOf(BookId("second")), second.id)
    store.moveAll(setOf(BookId("kept-first")), keptFirst.id)
    store.moveAll(setOf(BookId("kept-second")), keptSecond.id)
    val before = store.state.first()
    val covers = before.collections.associate { it.id to assertNotNull(store.coverFile(it)) }
    val expected = before.copy(
      collections = listOf(keptFirst, keptSecond),
      bookFolders = mapOf("kept-first" to keptFirst.id, "kept-second" to keptSecond.id),
    )

    store.state.test {
      assertEquals(before, awaitItem())

      store.deleteAll(listOf(second.id, first.id, second.id, first.id))

      assertEquals(expected, awaitItem())
      assertEquals(expected, persisted(root))
      expectNoEvents()
    }
    assertFalse(covers.getValue(first.id).exists())
    assertFalse(covers.getValue(second.id).exists())
    assertTrue(covers.getValue(keptFirst.id).isFile)
    assertTrue(covers.getValue(keptSecond.id).isFile)
    assertEquals(
      setOf(covers.getValue(keptFirst.id).name, covers.getValue(keptSecond.id).name),
      File(root, "shelf-collection-covers").listFiles().orEmpty().mapTo(mutableSetOf()) { it.name },
    )
    assertEquals("untouched audio", audio.readText())
    assertContentEquals(sourceBytes, source.readBytes())
  }

  @Test
  fun `a stale id anywhere in a batch preserves all metadata memberships and covers`() = runTest {
    val root = files.newFolder()
    val source = coverSource()
    val store = store(root)
    for (name in listOf("First", "Second", "Stale")) {
      store.save(null, name, Uri.fromFile(source), false)
    }
    val (first, second, stale) = store.state.first().collections
    store.moveAll(setOf(BookId("first-book")), first.id)
    store.moveAll(setOf(BookId("second-book")), second.id)
    store.deleteAll(listOf(stale.id))
    val before = store.state.first()
    val bytes = metadata(root).readBytes()
    val covers = before.collections.associate { folder ->
      val file = assertNotNull(store.coverFile(folder))
      file to file.readBytes()
    }
    val selections = listOf(
      listOf(stale.id, first.id, second.id),
      listOf(first.id, stale.id, second.id),
      listOf(first.id, second.id, stale.id),
      listOf(first.id, "", second.id, first.id),
    )

    store.state.test {
      assertEquals(before, awaitItem())
      for (ids in selections) {
        assertFailsWith<IllegalArgumentException> { store.deleteAll(ids) }

        assertEquals(before, store.state.first())
        assertContentEquals(bytes, metadata(root).readBytes())
        covers.forEach { (file, coverBytes) -> assertContentEquals(coverBytes, file.readBytes()) }
        expectNoEvents()
      }
    }
  }

  @Test
  fun `empty batches are repeatable and leave existing or uninitialized storage untouched`() = runTest {
    val unusedRoot = files.newFolder()
    val unusedStore = store(unusedRoot)
    repeat(3) { unusedStore.deleteAll(emptyList()) }
    assertFalse(File(unusedRoot, "datastore").exists())
    assertFalse(File(unusedRoot, "shelf-collection-covers").exists())

    val root = files.newFolder()
    val store = store(root)
    store.save(null, "Keep", Uri.fromFile(coverSource()), false)
    val folder = store.state.first().collections.single()
    store.moveAll(setOf(BookId("kept-book")), folder.id)
    val before = store.state.first()
    val bytes = metadata(root).readBytes()
    val cover = assertNotNull(store.coverFile(folder))
    val coverBytes = cover.readBytes()

    store.state.test {
      assertEquals(before, awaitItem())
      repeat(3) { store.deleteAll(emptyList()) }

      assertEquals(before, store.state.first())
      assertContentEquals(bytes, metadata(root).readBytes())
      assertContentEquals(coverBytes, cover.readBytes())
      expectNoEvents()
    }
  }

  @Test
  fun `cancellation before deletion preserves metadata and every cover`() = runTest {
    val root = files.newFolder()
    val store = store(root)
    val source = coverSource()
    store.save(null, "First", Uri.fromFile(source), false)
    store.save(null, "Second", Uri.fromFile(source), false)
    val folders = store.state.first().collections
    store.moveAll(setOf(BookId("first-book")), folders.first().id)
    val before = store.state.first()
    val bytes = metadata(root).readBytes()
    val covers = folders.map { assertNotNull(store.coverFile(it)) }

    val deleting = launch {
      currentCoroutineContext().cancel()
      store.deleteAll(folders.map { it.id })
    }
    deleting.join()

    assertTrue(deleting.isCancelled)
    assertEquals(before, store.state.first())
    assertContentEquals(bytes, metadata(root).readBytes())
    covers.forEach { assertTrue(it.isFile) }
  }

  @Test
  fun `canceled deletion waiting for another edit cannot remove folders or covers`() = runTest {
    val root = files.newFolder()
    val store = store(root)
    val source = coverSource()
    store.save(null, "First", Uri.fromFile(source), false)
    store.save(null, "Second", Uri.fromFile(source), false)
    val before = store.state.first()
    val bytes = metadata(root).readBytes()
    val covers = before.collections.map { assertNotNull(store.coverFile(it)) }
    val registrationStarted = CompletableDeferred<Unit>()
    val finishRegistration = CompletableDeferred<Unit>()
    val editing = async {
      store.importBooks("First", emptyList()) {
        registrationStarted.complete(Unit)
        finishRegistration.await()
      }
    }
    try {
      registrationStarted.await()
      val deletionStarted = CompletableDeferred<Unit>()
      val deleting = launch {
        deletionStarted.complete(Unit)
        store.deleteAll(before.collections.map { it.id })
      }
      deletionStarted.await()
      deleting.cancel()
      deleting.join()

      assertTrue(deleting.isCancelled)
      assertEquals(before, store.state.first())
      assertContentEquals(bytes, metadata(root).readBytes())
      covers.forEach { assertTrue(it.isFile) }
    } finally {
      finishRegistration.complete(Unit)
      editing.await()
    }
    assertEquals(before, persisted(root))
  }

  @Test
  fun `cancellation when committed covers are released still cleans every selected cover`() = runTest {
    val root = files.newFolder()
    var deletingJob: Job? = null
    var releasedCovers = 0
    lateinit var expected: ShelfCollectionsState
    // After initialization, cover release resolves filesDir again after the metadata commit.
    val store = store(root) {
      deletingJob?.let { job ->
        assertEquals(expected, persisted(root))
        releasedCovers++
        job.cancel()
      }
    }
    val source = coverSource()
    store.save(null, "First", Uri.fromFile(source), false)
    store.save(null, "Keep", Uri.fromFile(source), false)
    store.save(null, "Second", Uri.fromFile(source), false)
    val (first, kept, second) = store.state.first().collections
    store.moveAll(setOf(BookId("first-book")), first.id)
    store.moveAll(setOf(BookId("second-book")), second.id)
    store.moveAll(setOf(BookId("kept-book")), kept.id)
    val covers = listOf(first, second).map { assertNotNull(store.coverFile(it)) }
    val keptCover = assertNotNull(store.coverFile(kept))
    expected = store.state.first().copy(
      collections = listOf(kept),
      bookFolders = mapOf("kept-book" to kept.id),
    )

    val deleting = launch {
      deletingJob = currentCoroutineContext().job
      store.deleteAll(listOf(first.id, second.id))
    }
    deleting.join()
    deletingJob = null

    assertTrue(deleting.isCancelled)
    assertEquals(2, releasedCovers)
    assertEquals(expected, store.state.first())
    assertEquals(expected, persisted(root))
    covers.forEach { assertFalse(it.exists()) }
    assertTrue(keptCover.isFile)
  }

  private fun coverSource(): File = files.newFile("source.png").also {
    assertTrue(ImageIO.write(BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB), "png", it))
  }

  private fun metadata(root: File): File = File(root, "datastore/shelfCollections.json")

  private fun persisted(root: File): ShelfCollectionsState = Json.decodeFromString(metadata(root).readText())

  private fun store(
    root: File,
    onFilesDirAccess: () -> Unit = {},
  ): ShelfCollectionsStore {
    val resolver = ApplicationProvider.getApplicationContext<Application>().contentResolver
    return ShelfCollectionsStore(
      mockk<Application> {
        every { filesDir } answers {
          onFilesDirAccess()
          root
        }
        every { contentResolver } returns resolver
      },
    )
  }
}
