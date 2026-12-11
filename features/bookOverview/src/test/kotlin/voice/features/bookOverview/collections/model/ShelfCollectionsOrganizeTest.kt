package voice.features.bookOverview.collections.model

import android.app.Application
import android.net.Uri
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
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class ShelfCollectionsOrganizeTest {
  @get:Rule
  val files = TemporaryFolder()

  @Test
  fun `reorder applies the requested order and keeps the folders it does not mention`() = runTest {
    val root = files.newFolder()
    val store = store(root)
    for (name in listOf("First", "Second", "Third")) {
      store.save(null, name, null, false)
    }
    val (first, second, third) = store.state.first().collections

    store.reorder(listOf(third.id, first.id, "missing", third.id))

    assertEquals(listOf(third, first, second), store.state.first().collections)
    assertEquals(listOf(third, first, second), persisted(root).collections)
  }

  @Test
  fun `reorder with the current order keeps every folder where it is`() = runTest {
    val root = files.newFolder()
    val store = store(root)
    for (name in listOf("First", "Second")) {
      store.save(null, name, null, false)
    }
    val before = store.state.first()

    store.reorder(before.collections.map { it.id })
    store.reorder(emptyList())

    assertEquals(before, store.state.first())
    assertEquals(before, persisted(root))
  }

  @Test
  fun `merge files the books of the dissolved folders into the kept one and releases their covers`() = runTest {
    val root = files.newFolder()
    val source = coverSource()
    val store = store(root)
    for (name in listOf("First", "Second", "Third")) {
      store.save(null, name, Uri.fromFile(source), false)
    }
    val (first, second, third) = store.state.first().collections
    store.moveAll(setOf(BookId("a")), first.id)
    store.moveAll(setOf(BookId("b")), second.id)
    store.moveAll(setOf(BookId("c")), third.id)
    val covers = listOf(first, second, third).associate { it.id to assertNotNull(store.coverFile(it)) }

    store.merge(listOf(first.id, second.id), third.id)

    val after = store.state.first()
    assertEquals(listOf(third), after.collections)
    assertEquals(mapOf("a" to third.id, "b" to third.id, "c" to third.id), after.bookFolders)
    assertEquals(after, persisted(root))
    assertFalse(covers.getValue(first.id).exists())
    assertFalse(covers.getValue(second.id).exists())
    assertTrue(covers.getValue(third.id).isFile)
  }

  @Test
  fun `merge keeps the target and leaves everything untouched for an unknown folder`() = runTest {
    val root = files.newFolder()
    val store = store(root)
    for (name in listOf("First", "Second")) {
      store.save(null, name, null, false)
    }
    val (first, second) = store.state.first().collections
    store.moveAll(setOf(BookId("a")), first.id)
    val before = store.state.first()

    // the target is never dissolved, so merging a folder into itself is a no-op
    store.merge(listOf(first.id), first.id)
    assertEquals(before, store.state.first())

    assertFailsWith<IllegalArgumentException> { store.merge(listOf(first.id), "missing") }
    assertFailsWith<IllegalArgumentException> { store.merge(listOf("missing"), second.id) }
    assertEquals(before, store.state.first())
    assertEquals(before, persisted(root))
  }

  private fun coverSource(): File = files.newFile("source.png").also {
    assertTrue(ImageIO.write(BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB), "png", it))
  }

  private fun metadata(root: File): File = File(root, "datastore/shelfCollections.json")

  private fun persisted(root: File): ShelfCollectionsState = Json.decodeFromString(metadata(root).readText())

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
