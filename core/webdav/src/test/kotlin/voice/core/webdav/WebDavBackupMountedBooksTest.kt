package voice.core.webdav

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import voice.core.data.Book
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.backup.BackupBookMountFilter
import voice.core.data.backup.BookImportState
import voice.core.data.repo.BookRepository
import voice.core.data.repo.ChapterRepo
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(AndroidJUnit4::class)
class WebDavBackupMountedBooksTest {

  private val repository = mockk<BookRepository>()
  private val imports = mockk<BookImportState>()
  private val chapters = mockk<ChapterRepo>()
  private val credentialResolver = mockk<WebDavCredentialResolver>()

  private fun service(mountFilters: Set<BackupBookMountFilter>): WebDavBackupService {
    return WebDavBackupService(
      client = WebDavClient(),
      resolver = credentialResolver,
      bookRepository = repository,
      chapterRepo = chapters,
      importState = imports,
      serversStore = MemoryDataStore(emptyList<WebDavServer>()),
      targetStore = MemoryDataStore(WebDavBackupTarget()),
      contributors = emptySet(),
      originResolvers = emptySet(),
      mountFilters = mountFilters,
      preparers = emptySet(),
    )
  }

  @Test
  fun `a book of an unmounted source leaves the backup list`() = runTest {
    val local = book("content://library/a")
    val remote = book("http://nas.test/yousheng/book")
    coEvery { repository.all() } returns listOf(local, remote)

    val listed = service(setOf(webDavFilter(mounted = false))).localBooks()

    assertEquals(listOf("content://library/a"), listed.map { it.id })
  }

  @Test
  fun `a book of a mounted source stays in the backup list`() = runTest {
    val local = book("content://library/a")
    val remote = book("http://nas.test/yousheng/book")
    coEvery { repository.all() } returns listOf(local, remote)

    val listed = service(setOf(webDavFilter(mounted = true))).localBooks()

    assertEquals(listOf("content://library/a", "http://nas.test/yousheng/book"), listed.map { it.id })
  }

  @Test
  fun `no filter keeps every book`() = runTest {
    val local = book("content://library/a")
    val remote = book("http://nas.test/yousheng/book")
    coEvery { repository.all() } returns listOf(local, remote)

    val listed = service(emptySet()).localBooks()

    assertEquals(2, listed.size)
  }

  @Test
  fun `a failing filter does not drop books`() = runTest {
    val local = book("content://library/a")
    val remote = book("http://nas.test/yousheng/book")
    coEvery { repository.all() } returns listOf(local, remote)

    val failing = object : BackupBookMountFilter {
      override suspend fun mountState(bookIds: List<String>): Map<String, Boolean> {
        throw IllegalStateException("store unavailable")
      }
    }

    val listed = service(setOf(failing)).localBooks()

    assertEquals(2, listed.size)
  }

  private fun webDavFilter(mounted: Boolean) = object : BackupBookMountFilter {
    override suspend fun mountState(bookIds: List<String>): Map<String, Boolean> {
      return bookIds.filter { it.startsWith("http") }.associateWith { mounted }
    }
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
