package voice.core.webdav

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import voice.core.data.BookId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class WebDavRemoteBookSourcesTest {
  private lateinit var server: MockWebServer

  @Before
  fun setUp() {
    server = MockWebServer()
    server.start()
  }

  @After
  fun tearDown() {
    server.close()
  }

  @Test
  fun `both legacy modes are mappings and never produce scanner books`() = runTest {
    val stored = WebDavBookSource.Mode.entries.map { mode ->
      source().copy(mode = mode, url = "$root/$mode", lastExpandedUrls = listOf("$root/$mode/book"))
    }
    val sources = MemoryDataStore(stored)
    val provider = remoteBookSources(sources)

    assertTrue(provider.hasAnyBooks())
    assertEquals(emptyList(), provider.books().first())
    assertEquals(stored, sources.data.first())
    assertEquals(0, server.requestCount)
  }

  @Test
  fun `empty mappings report no books`() = runTest {
    val provider = remoteBookSources(MemoryDataStore(emptyList()))
    assertFalse(provider.hasAnyBooks())
    assertEquals(emptyList(), provider.books().first())
    assertEquals(0, server.requestCount)
  }

  @Test
  fun `removing a registration ignores trailing slash and leaves other mappings`() = runTest {
    val other = source().copy(url = "$root/other")
    val sources = MemoryDataStore(listOf(source(), other))

    assertTrue(remoteBookSources(sources).removeBookRegistration(BookId("$root/")))
    assertEquals(listOf(other), sources.data.first())
  }

  @Test
  fun `legacy child removal retains root and exclusion metadata without scanning`() = runTest {
    val stored = source().copy(lastExpandedUrls = listOf("$root/one", "$root/two"))
    val sources = MemoryDataStore(listOf(stored))
    val provider = remoteBookSources(sources)

    assertTrue(provider.removeBookRegistration(BookId("$root/one")))
    assertEquals(listOf(stored.copy(lastExpandedUrls = listOf("$root/two"), excludedUrls = listOf("$root/one"))), sources.data.first())
    assertEquals(emptyList(), provider.books().first())
    assertEquals(0, server.requestCount)
  }

  @Test
  fun `removing an unknown book keeps mappings`() = runTest {
    val sources = MemoryDataStore(listOf(source()))
    assertFalse(remoteBookSources(sources).removeBookRegistration(BookId("https://other.example/dav/Book")))
    assertEquals(listOf(source()), sources.data.first())
  }

  private val root: String get() = server.url("/dav").toString().trimEnd('/')

  private fun source(): WebDavBookSource = WebDavBookSource("server", root, "NAS", WebDavBookSource.Mode.LibraryRoot)

  private fun remoteBookSources(sources: MemoryDataStore<List<WebDavBookSource>>): WebDavRemoteBookSources = WebDavRemoteBookSources(
    sourcesStore = sources,
  )
}
