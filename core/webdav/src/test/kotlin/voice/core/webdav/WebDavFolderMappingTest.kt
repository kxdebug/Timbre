package voice.core.webdav

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.runner.RunWith
import voice.core.common.RemoteLibraryMutationGate
import voice.core.data.BookId
import voice.core.data.repo.RemoteUrlMigration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

@RunWith(AndroidJUnit4::class)
class WebDavFolderMappingTest {
  @Test
  fun `mapping stores only normalized root without listing or importing books`() = runTest {
    val fixture = Fixture()
    fixture.library.mapFolder(ID, "$ROOT/Library/", "Library")

    assertEquals(
      listOf(WebDavBookSource(ID, "$ROOT/Library", "Library", WebDavBookSource.Mode.LibraryRoot, isDirectory = true)),
      fixture.library.bookSources().first(),
    )
    coVerify(exactly = 0) { val _ = fixture.client.list(any(), any(), any()) }
    assertEquals(BookId("$ROOT/old-book"), fixture.current.data.first())
  }

  @Test
  fun `mapping same URL updates its name while retaining legacy fields and other mappings`() = runTest {
    val legacy =
      WebDavBookSource(
        ID,
        "$ROOT/Library/",
        "Old",
        WebDavBookSource.Mode.SingleBook,
        listOf("$ROOT/Library/book"),
        listOf("$ROOT/Library/removed"),
      )
    val other = legacy.copy(url = "$ROOT/Other")
    val fixture = Fixture(listOf(legacy, other))

    fixture.library.mapFolder(ID, "$ROOT/Library", "New")
    fixture.library.mapFolder(ID, "$ROOT/Library/", "New")

    assertEquals(listOf(other, legacy.copy(url = "$ROOT/Library", displayName = "New", isDirectory = true)), fixture.sources.data.first())
  }

  @Test
  fun `both legacy source modes still decode without rewriting HTTP identities`() = runTest {
    @Suppress("ktlint:standard:max-line-length")
    val legacy = """[{"serverId":"nas","url":"https://nas.example/dav/book.mp3","displayName":"Book","mode":"SingleBook"},{"serverId":"nas","url":"https://nas.example/dav/Library","displayName":"Library","mode":"LibraryRoot","lastExpandedUrls":["https://nas.example/dav/Library/book"],"excludedUrls":["https://nas.example/dav/Library/removed"]}]"""
    val decoded = Json.decodeFromString<List<WebDavBookSource>>(legacy)
    val fixture = Fixture(decoded)

    assertEquals(decoded, fixture.library.bookSources().first())
    assertEquals(BookId("$ROOT/book.mp3"), BookId(decoded.first().url))
    assertEquals(decoded, Json.decodeFromString<List<WebDavBookSource>>(Json.encodeToString(decoded)))
  }

  @Test
  fun `mapping rejects missing server and URLs outside its current address without writing`() = runTest {
    val fixture = Fixture()
    assertFailsWith<IllegalArgumentException> { fixture.library.mapFolder("missing", ROOT, "Missing") }
    assertFailsWith<IllegalArgumentException> { fixture.library.mapFolder(ID, "${ROOT}2/Library", "Outside") }
    assertFailsWith<IllegalArgumentException> { fixture.library.mapFolder(ID, "https://elsewhere.example/dav", "Other") }
    assertEquals(emptyList(), fixture.sources.data.first())
  }

  @Test
  fun `removing a mapping preserves current playback identity`() = runTest {
    val fixture = Fixture()
    fixture.library.mapFolder(ID, "$ROOT/Library", "Library")
    fixture.library.removeBookSource(fixture.library.bookSources().first().single())
    assertEquals(emptyList(), fixture.sources.data.first())
    assertEquals(BookId("$ROOT/old-book"), fixture.current.data.first())
  }

  @Test
  fun `removing a legacy mapping with trailing slash preserves unrelated entries`() = runTest {
    val legacy = WebDavBookSource(ID, "$ROOT/Library/", "Legacy", WebDavBookSource.Mode.SingleBook)
    val other = legacy.copy(url = "$ROOT/Other")
    val fixture = Fixture(listOf(legacy, other))
    fixture.library.removeBookSource(legacy)
    assertEquals(listOf(other), fixture.sources.data.first())
    assertEquals(BookId("$ROOT/old-book"), fixture.current.data.first())
  }

  private class Fixture(initial: List<WebDavBookSource> = emptyList()) {
    val sources = MemoryDataStore(initial)
    val current = MemoryDataStore<BookId?>(BookId("$ROOT/old-book"))
    val client = mockk<WebDavClient>()
    private val migration = mockk<RemoteUrlMigration> { coEvery { pending(any()) } returns emptyList() }
    val library = WebDavLibrary(
      serversStore = MemoryDataStore(listOf(WebDavServer(ID, "NAS", ROOT, "user", "secret"))),
      sourcesStore = sources,
      secrets = testWebDavSecrets(),
      client = client,
      resolver = mockk(),
      remoteUrlMigration = migration,
      currentBookStore = current,
      mutationGate = RemoteLibraryMutationGate(),
    )
  }

  private companion object {
    const val ID = "nas"
    const val ROOT = "https://nas.example/dav"
  }
}
