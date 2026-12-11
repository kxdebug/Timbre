package voice.features.bookOverview.collections.model

import android.app.Application
import android.content.ContentResolver
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.shadows.ShadowBitmapFactory
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class ShelfCollectionCoversTest {
  @get:Rule
  val files = TemporaryFolder()

  @Test
  fun `cover paths accept only generated filenames`() {
    val root = files.newFolder()
    val covers = covers(root)
    val valid = "12345678-abcd-1234-abcd-123456789abc.png"

    assertEquals(File(root, "shelf-collection-covers/$valid"), covers.file(valid))
    for (name in listOf(null, "", "../$valid", "/$valid", "subdir/$valid", valid.replace(".png", ".jpg"))) {
      assertNull(covers.file(name))
    }
  }

  @Test
  fun `unsupported source URI does not create a cover directory`() = runTest {
    val root = files.newFolder()
    val covers = covers(root)

    assertFailsWith<IllegalArgumentException> { covers.copy(Uri.parse("https://example.invalid/cover.png")) }

    assertTrue(root.listFiles().orEmpty().isEmpty())
  }

  @Test
  fun `invalid image data leaves no copied or temporary cover`() = runTest {
    val root = files.newFolder()
    val source = Uri.parse("content://example.invalid/invalid-cover")
    val resolver = mockk<ContentResolver> {
      every { openInputStream(source) } returns ByteArrayInputStream("not an image".toByteArray())
    }

    ShadowBitmapFactory.setAllowInvalidImageData(false)
    try {
      assertFailsWith<IllegalArgumentException> { covers(root, resolver).copy(source) }
    } finally {
      ShadowBitmapFactory.setAllowInvalidImageData(true)
    }

    assertTrue(File(root, "shelf-collection-covers").listFiles().orEmpty().isEmpty())
  }

  @Test
  fun `failed or canceled source reads close the stream and clean temporary covers`() = runTest {
    val root = files.newFolder()
    val source = Uri.parse("content://example.invalid/interrupted-cover")
    val resolver = mockk<ContentResolver>()
    val covers = covers(root, resolver)
    for (failure in listOf(IOException("read failed"), CancellationException("cancelled"))) {
      var closed = false
      val input = object : InputStream() {
        override fun read(): Int = throw failure
        override fun close() {
          closed = true
        }
      }
      every { resolver.openInputStream(source) } returns input

      when (failure) {
        is CancellationException -> assertFailsWith<CancellationException> { covers.copy(source) }
        else -> assertFailsWith<IOException> { covers.copy(source) }
      }

      assertTrue(closed)
      assertTrue(File(root, "shelf-collection-covers").listFiles().orEmpty().isEmpty())
    }
  }

  private fun covers(
    root: File,
    resolver: ContentResolver = mockk(),
  ): ShelfCollectionCovers = ShelfCollectionCovers(
    mockk<Application> {
      every { filesDir } returns root
      every { contentResolver } returns resolver
    },
  )
}
