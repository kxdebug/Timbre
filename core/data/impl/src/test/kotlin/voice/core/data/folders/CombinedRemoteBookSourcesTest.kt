package voice.core.data.folders

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import voice.core.data.BookId
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class CombinedRemoteBookSourcesTest {
  @Test fun combinesProvidersAndRemovesOnlyTheMatchingRegistration() = runTest {
    val webdav = Source("https://nas/book")
    val cloud = Source("cloud://quark/account/folder")
    val sources = CombinedRemoteBookSources(setOf(webdav, cloud))
    assertEquals(2, sources.books().first().size)
    assertTrue(sources.hasAnyBooks())
    assertTrue(sources.removeBookRegistration(BookId("cloud://quark/account/folder")))
    assertEquals(listOf("https://nas/book"), sources.books().first().map { it.uri.toString() })
    assertFalse(sources.removeBookRegistration(BookId("cloud://quark/another/folder")))
  }

  @Test fun anEmptyProviderSetStillEmits() = runTest {
    val sources = CombinedRemoteBookSources(emptySet())
    assertTrue(sources.books().first().isEmpty())
    assertFalse(sources.hasAnyBooks())
  }

  @Test fun aFailedProviderCannotPublishAnIncompleteSnapshot() = runTest {
    val webdav = Source("https://nas/book")
    val cloud = mockk<RemoteBookSources>()
    every { cloud.books() } returns flow { throw IOException("Cloud unavailable") }
    val sources = CombinedRemoteBookSources(setOf(webdav, cloud))

    val error = assertFailsWith<IOException> { sources.books().first() }

    assertEquals("Cloud unavailable", error.message)
  }

  private class Source(uri: String) : RemoteBookSources {
    private val state = MutableStateFlow(listOf(DocumentFileWithUri(mockk(), Uri.parse(uri))))
    override fun books() = state
    override suspend fun hasAnyBooks() = state.value.isNotEmpty()
    override suspend fun removeBookRegistration(bookId: BookId): Boolean {
      val before = state.value
      state.value = before.filterNot { BookId(it.uri) == bookId }
      return before != state.value
    }
  }
}
