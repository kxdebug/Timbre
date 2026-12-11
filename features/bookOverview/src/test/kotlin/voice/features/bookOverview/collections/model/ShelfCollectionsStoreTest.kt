package voice.features.bookOverview.collections.model

import android.app.Application
import android.content.ContentResolver
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import voice.core.data.BookId
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class ShelfCollectionsStoreTest {
  @get:Rule
  val files = TemporaryFolder()

  @Test
  fun `create folder hint acknowledgement is stored once and survives reopening`() = runTest {
    val root = files.newFolder()
    val store = store(root)

    assertFalse(store.state.first().createFolderHintShown)
    store.markCreateFolderHintShown()
    store.markCreateFolderHintShown()

    assertTrue(store.state.first().createFolderHintShown)
    val persisted = File(root, "datastore/shelfCollections.json").readText()
    assertTrue(Json.decodeFromString<ShelfCollectionsState>(persisted).createFolderHintShown)
  }

  @Test
  fun `trim and validate names without changing collection order on edit`() = runTest {
    val store = store(files.newFolder())
    assertEquals(ShelfCollectionsState(), store.state.first())
    store.save(null, "  History  ", null, false)
    store.save(null, "x".repeat(60), null, false)
    val before = store.state.first()
    val id = before.collections.first().id

    assertFailsWith<IllegalArgumentException> { store.save(null, "history", null, false) }
    assertFailsWith<IllegalArgumentException> { store.save(null, " \t ", null, false) }
    assertFailsWith<IllegalArgumentException> { store.save(null, "x".repeat(61), null, false) }
    assertFailsWith<IllegalArgumentException> { store.save(before.collections.last().id, "HISTORY", null, false) }
    assertEquals(before, store.state.first())

    store.save(id, "HISTORY", null, false)
    assertEquals(before.collections.map { it.id }, store.state.first().collections.map { it.id })
    assertEquals("HISTORY", store.state.first().collections.first().name)
  }

  @Test
  fun `invalid name characters leave existing metadata unchanged`() = runTest {
    val store = store(files.newFolder())
    store.save(null, "History", null, false)
    val before = store.state.first()
    val id = before.collections.single().id
    val invalidNames = listOf(
      "New\nName", "New\rName", "New\tName", "New\u0000Name", "New\u007fName",
      "New\u0085Name", "New\u2028Name", "New\u2029Name", "\nHistory",
    )
    for (name in invalidNames) {
      assertFailsWith<IllegalArgumentException> { store.save(id, name, null, false) }
      assertFailsWith<IllegalArgumentException> { store.save(null, name, null, false) }
    }
    assertEquals(before, store.state.first())
  }

  @Test
  fun `move and delete change only collection metadata and reject stale ids`() = runTest {
    val root = files.newFolder()
    val audio = files.newFile("book.mp3").apply { writeText("untouched") }
    val first = BookId(Uri.fromFile(audio).toString())
    val second = BookId("https://example.invalid/audio/book")
    val store = store(root)
    store.save(null, "A", null, false)
    store.save(null, "B", null, false)
    val (a, b) = store.state.first().collections
    store.moveAll(setOf(first), a.id)
    store.moveAll(setOf(first), b.id)
    store.moveAll(setOf(second), b.id)
    assertEquals(mapOf(first.value to b.id, second.value to b.id), store.state.first().bookFolders)
    store.moveAll(setOf(second), null)
    assertEquals(mapOf(first.value to b.id), store.state.first().bookFolders)
    store.deleteAll(listOf(b.id))

    val expected = ShelfCollectionsState(collections = listOf(a))
    assertEquals(expected, store.state.first())
    val persisted = File(root, "datastore/shelfCollections.json").readText()
    assertEquals(expected, Json.decodeFromString<ShelfCollectionsState>(persisted))
    assertEquals("untouched", audio.readText())
    assertFailsWith<IllegalArgumentException> { store.save(b.id, "Stale", null, false) }
    assertFailsWith<IllegalArgumentException> { store.deleteAll(listOf(b.id)) }
    assertFailsWith<IllegalArgumentException> { store.moveAll(setOf(first), b.id) }
    assertEquals(expected, store.state.first())
  }

  @Test
  fun `editing a collection removed outside the editor cannot recreate it`() = runTest {
    val store = store(files.newFolder())
    store.save(null, "History", null, false)
    store.save(null, "Science", null, false)
    val (removed, retained) = store.state.first().collections
    store.deleteAll(listOf(removed.id))
    val expected = store.state.first()

    val error = assertFailsWith<IllegalArgumentException> {
      store.save(removed.id, "Resurrected history", null, false)
    }

    assertEquals("Collection no longer exists", error.message)
    assertEquals(expected, store.state.first())
    assertEquals(listOf(retained), store.state.first().collections)
  }

  @Test
  fun `move all assigns distinct selections and moves them back without touching other books`() = runTest {
    val store = store(files.newFolder())
    store.save(null, "Source", null, false)
    store.save(null, "Destination", null, false)
    val (source, destination) = store.state.first().collections
    val first = BookId("first")
    val second = BookId("second")
    val unselected = BookId("unselected")
    store.moveAll(setOf(first), source.id)
    store.moveAll(setOf(unselected), destination.id)

    val selection = listOf(first, second, first)
    store.moveAll(selection, destination.id)
    assertEquals(
      mapOf(first.value to destination.id, second.value to destination.id, unselected.value to destination.id),
      store.state.first().bookFolders,
    )

    store.moveAll(selection, null)
    assertEquals(mapOf(unselected.value to destination.id), store.state.first().bookFolders)
  }

  @Test
  fun `move all to a deleted destination leaves all original memberships intact`() = runTest {
    val root = files.newFolder()
    val store = store(root)
    store.save(null, "Source", null, false)
    store.save(null, "Destination", null, false)
    val (source, destination) = store.state.first().collections
    val first = BookId("first")
    val second = BookId("second")
    store.moveAll(setOf(first), source.id)
    store.deleteAll(listOf(destination.id))
    val before = store.state.first()

    assertFailsWith<IllegalArgumentException> { store.moveAll(listOf(first, second), destination.id) }

    assertEquals(before, store.state.first())
    val persisted = File(root, "datastore/shelfCollections.json").readText()
    assertEquals(before, Json.decodeFromString<ShelfCollectionsState>(persisted))
  }

  @Test
  fun `concurrent saves and moves preserve all successful changes`() = runTest {
    val store = store(files.newFolder())
    val failures = coroutineScope {
      (0 until 10).map {
        async {
          try {
            store.save(null, if (it % 2 == 0) "Shared" else "shared", null, false)
            false
          } catch (_: IllegalArgumentException) {
            true
          }
        }
      }.awaitAll()
    }
    assertEquals(9, failures.count { it })
    val folder = store.state.first().collections.single()
    coroutineScope {
      (0 until 15).map { n ->
        async { store.moveAll(setOf(BookId("book-$n")), folder.id) }
      }.awaitAll()
    }
    assertEquals((0 until 15).associate { "book-$it" to folder.id }, store.state.first().bookFolders)
  }

  @Test
  fun `cover is copied and downsampled and obsolete cover files are removed`() = runTest {
    val root = files.newFolder()
    val store = store(root)
    val image = files.newFile("source.png")
    assertTrue(ImageIO.write(BufferedImage(1024, 256, BufferedImage.TYPE_INT_RGB), "png", image))
    val originalBytes = image.readBytes()
    store.save(null, "Images", Uri.fromFile(image), false)
    val first = store.state.first().collections.single()
    val firstFile = assertNotNull(store.coverFile(first))
    assertTrue(firstFile.isFile)
    assertContentEquals(originalBytes, image.readBytes())
    assertNull(store.coverFile(first.copy(coverFileName = "../source.png")))

    val thumb = assertNotNull(ImageIO.read(firstFile))
    assertEquals(512, thumb.width)
    assertEquals(128, thumb.height)
    store.save(first.id, "Renamed", null, false)
    assertEquals(firstFile, store.coverFile(store.state.first().collections.single()))
    store.save(first.id, "Renamed", Uri.fromFile(image), false)
    val next = store.state.first().collections.single()
    val nextFile = assertNotNull(store.coverFile(next))
    assertNotEquals(firstFile, nextFile)
    assertFalse(firstFile.exists())
    assertTrue(nextFile.isFile)
    store.save(first.id, "Renamed", null, true)
    assertNull(store.coverFile(store.state.first().collections.single()))
    assertFalse(nextFile.exists())
    assertContentEquals(originalBytes, image.readBytes())
  }

  @Test
  fun `deleting a collection removes its cover and preserves other folders and source image`() = runTest {
    val root = files.newFolder()
    val store = store(root)
    val image = files.newFile("delete-source.png")
    assertTrue(ImageIO.write(BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB), "png", image))
    val sourceBytes = image.readBytes()
    store.save(null, "Images", Uri.fromFile(image), false)
    store.save(null, "Keep", null, false)
    val (removed, kept) = store.state.first().collections
    val cover = assertNotNull(store.coverFile(removed))
    val moved = BookId("moved")
    val untouched = BookId("untouched")
    store.moveAll(setOf(moved), removed.id)
    store.moveAll(setOf(untouched), kept.id)

    store.deleteAll(listOf(removed.id))

    assertFalse(cover.exists())
    assertEquals(listOf(kept), store.state.first().collections)
    assertEquals(mapOf(untouched.value to kept.id), store.state.first().bookFolders)
    assertContentEquals(sourceBytes, image.readBytes())
  }

  @Test
  fun `failed cover reads and oversized covers leave metadata and cover directory unchanged`() = runTest {
    val root = files.newFolder()
    val source = Uri.parse("content://example.invalid/cover")
    val resolver = mockk<ContentResolver> {
      every { openInputStream(source) } returns null
    }
    val store = store(root, resolver)
    store.save(null, "Unchanged", null, false)
    val before = store.state.first()
    val id = before.collections.single().id
    assertFailsWith<IOException> { store.save(id, "Missing", source, false) }
    every { resolver.openInputStream(source) } returns ByteArrayInputStream(ByteArray(16 * 1024 * 1024 + 1))
    assertFailsWith<IllegalArgumentException> { store.save(id, "Oversized", source, false) }
    assertFailsWith<IllegalArgumentException> { store.save(id, "Conflict", source, true) }
    assertEquals(before, store.state.first())
    assertTrue(File(root, "shelf-collection-covers").listFiles().orEmpty().isEmpty())
  }

  private fun store(
    root: File,
    resolver: ContentResolver = ApplicationProvider.getApplicationContext<Application>().contentResolver,
  ): ShelfCollectionsStore = ShelfCollectionsStore(
    mockk<Application> {
      every { filesDir } returns root
      every { contentResolver } returns resolver
    },
  )
}
