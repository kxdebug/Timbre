package voice.core.webdav

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import voice.core.data.Book
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.backup.BookImportState
import voice.core.data.repo.BookRepository
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class WebDavBackupBookPreparerTest {

  private val library = mockk<WebDavLibrary>()
  private val playback = mockk<WebDavPlayback>()

  private val preparer = WebDavBackupBookPreparer(library, playback)

  private fun server() = WebDavServer(
    id = "server",
    name = "NAS",
    baseUrl = "http://nas.test",
    username = "u",
    encryptedPassword = "p",
  )

  private fun audio() = WebDavResource(
    url = "http://nas.test/yousheng/book/01.mp3",
    name = "01.mp3",
    isDirectory = false,
    contentLength = 1L,
    lastModified = 0L,
  )

  @Test
  fun `a book below a configured server is mapped and built`() = runTest {
    coEvery { library.servers() } returns kotlinx.coroutines.flow.flowOf(listOf(server()))
    coEvery { library.list("server", "http://nas.test/yousheng/book") } returns listOf(audio())
    coEvery { library.mapFolder("server", "http://nas.test/yousheng/book", "Book") } returns Unit
    coEvery { playback.prepare(any(), any(), any(), any(), any()) } returns book("http://nas.test/yousheng/book")

    assertTrue(preparer.prepare("http://nas.test/yousheng/book", "Book"))

    coVerify(exactly = 1) { library.mapFolder("server", "http://nas.test/yousheng/book", "Book") }
    coVerify(exactly = 1) { val _ = playback.prepare("server", "http://nas.test/yousheng/book", "Book", listOf(audio()), audio().url) }
  }

  @Test
  fun `a book of an unknown server is not prepared`() = runTest {
    coEvery { library.servers() } returns kotlinx.coroutines.flow.flowOf(emptyList())

    assertFalse(preparer.prepare("http://other.test/book", "Book"))

    coVerify(exactly = 0) { library.mapFolder(any(), any(), any()) }
  }

  @Test
  fun `a folder without audio is not prepared`() = runTest {
    coEvery { library.servers() } returns kotlinx.coroutines.flow.flowOf(listOf(server()))
    coEvery { library.list(any(), any()) } returns emptyList()

    assertFalse(preparer.prepare("http://nas.test/yousheng/book", "Book"))

    coVerify(exactly = 0) { library.mapFolder(any(), any(), any()) }
  }

  @Test
  fun `a failing server leaves the book alone`() = runTest {
    coEvery { library.servers() } returns kotlinx.coroutines.flow.flowOf(listOf(server()))
    coEvery { library.list(any(), any()) } throws IllegalStateException("offline")

    assertFalse(preparer.prepare("http://nas.test/yousheng/book", "Book"))
  }

  @Test
  fun `ids of other modules are not owned`() = runTest {
    assertFalse(preparer.prepare("cloud://quark/quark%3Au1/f1", "Book"))
    assertFalse(preparer.prepare("content://library/a", "Book"))
  }

  private fun book(id: String): Book {
    val chapterId = ChapterId("$id/1")
    val chapter = Chapter(chapterId, "Chapter", 1_000L, Instant.EPOCH, 0L, emptyList())
    return Book(
      BookContent(
        id = BookId(id),
        playbackSpeed = 1f,
        skipSilence = false,
        isActive = true,
        lastPlayedAt = Instant.EPOCH,
        author = null,
        name = "Book",
        addedAt = Instant.EPOCH,
        chapters = listOf(chapterId),
        currentChapter = chapterId,
        positionInChapter = 0L,
        cover = null,
        gain = 0f,
        genre = null,
        narrator = null,
        series = null,
        part = null,
      ),
      listOf(chapter),
    )
  }
}
