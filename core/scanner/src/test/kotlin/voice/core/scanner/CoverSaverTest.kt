package voice.core.scanner

import android.content.Context
import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import voice.core.data.Book
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.repo.BookRepository
import java.nio.file.Files
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class CoverSaverTest {

  private val tmp = Files.createTempDirectory("coverSaver").toFile()
  private val chapter = Chapter(
    id = ChapterId("content://books/one/1.mp3"),
    name = "Chapter 1",
    duration = 60_000L,
    fileLastModified = Instant.EPOCH,
    fileSize = 0L,
    markData = emptyList(),
  )
  private var book = Book(
    content = BookContent(
      id = BookId("content://books/one"),
      playbackSpeed = 1F,
      skipSilence = false,
      isActive = true,
      lastPlayedAt = Instant.EPOCH,
      author = null,
      name = "Book",
      addedAt = Instant.EPOCH,
      chapters = listOf(chapter.id),
      currentChapter = chapter.id,
      positionInChapter = 0L,
      cover = null,
      gain = 0F,
      genre = null,
      narrator = null,
      series = null,
      part = null,
    ),
    chapters = listOf(chapter),
  )

  // Stub outside the mockk builder because its scope shadows get/updateBook.
  private val repo = mockk<BookRepository>()

  init {
    coEvery { repo.get(book.id) } answers { book }
    coEvery { repo.updateBook(book.id, any()) } answers {
      book = book.update(secondArg<(BookContent) -> BookContent>())
    }
  }

  private val coverSaver = CoverSaver(
    repo = repo,
    context = mockk<Context> {
      every { filesDir } returns tmp
    },
  )

  @Test
  fun aUserSavedCoverIsMarkedAsUserChosen() = runTest {
    coverSaver.save(BookId("content://books/one"), bitmap(), fromUser = true)

    assertTrue(coverSaver.hasUserChosenCover(BookId("content://books/one")))
  }

  @Test
  fun anAutomaticallySavedCoverIsNotMarkedAsUserChosen() = runTest {
    coverSaver.save(BookId("content://books/one"), bitmap())

    assertFalse(coverSaver.hasUserChosenCover(BookId("content://books/one")))
  }

  private fun bitmap(): Bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
}
