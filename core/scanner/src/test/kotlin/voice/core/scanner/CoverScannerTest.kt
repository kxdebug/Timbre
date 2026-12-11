package voice.core.scanner

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withTimeout
import org.junit.runner.RunWith
import voice.core.common.PlaybackIoGate
import voice.core.data.Book
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.MarkData
import java.io.File
import java.nio.file.Files
import java.time.Instant
import kotlin.test.Test
import kotlin.time.Duration.Companion.minutes
import kotlin.uuid.Uuid

@RunWith(AndroidJUnit4::class)
class CoverScannerTest {

  private val tmp = Files.createTempDirectory("coverScanner").toFile()

  private val coverSaver = mockk<CoverSaver> {
    coEvery { save(any(), any(), any()) } just Runs
    coEvery { newBookCoverFile() } returns File(tmp, "cover-${Uuid.random()}.png")
    coEvery { setBookCover(any(), any()) } just Runs
    coEvery { clearCover(any()) } just Runs
    coEvery { markGeneratedCover(any()) } just Runs
    every { hasUserChosenCover(any()) } returns false
    every { hasGeneratedCover(any()) } returns false
  }
  private val coverExtractor = mockk<CoverExtractor> {
    coEvery { extractCover(any(), any()) } returns false
  }
  private val coverGenerator = mockk<CoverGenerator> {
    coEvery { create(any()) } returns mockk<Bitmap>()
  }

  private fun coverScanner(semaphore: Semaphore = Semaphore(4)): CoverScanner = CoverScanner(
    context = mockk {
      every { filesDir } returns tmp
    },
    coverSaver = coverSaver,
    coverExtractor = coverExtractor,
    coverGenerator = coverGenerator,
    playbackIoGate = PlaybackIoGate(),
    semaphore = semaphore,
  )

  @Test
  fun remoteBooksNeverEnterCoverIoEvenWhenAllPermitsAreTaken() = runBlocking {
    val scanner = coverScanner(Semaphore(1, acquiredPermits = 1))
    val books = listOf("http://nas/book", "https://nas/book", "cloud://quark/account/book").map { book(it) }

    withTimeout(1_000) { scanner.scan(books) }

    coVerify(exactly = 0) { coverExtractor.extractCoverIgnoringResult(any<Uri>(), any<File>()) }
    coVerify(exactly = 0) { coverSaver.save(any(), any(), any()) }
    coVerify(exactly = 0) { coverSaver.clearCover(any()) }
  }

  @Test
  fun mixedLibraryStillScansLocalBooksOnly() = runBlocking {
    val local = localBook()

    coverScanner().scan(listOf(remoteBook(), local, book("cloud://quark/account/book")))

    coVerify(exactly = 1) { coverExtractor.extractCoverIgnoringResult(Uri.parse(local.chapters.single().id.value), any<File>()) }
    coVerify(exactly = 1) { coverSaver.save(local.id, any(), any()) }
  }

  @Test
  fun localBooksStillExtractEmbeddedArtwork() {
    val scanner = coverScanner()
    val book = localBook()

    runBlocking {
      scanner.scan(listOf(book))
    }

    coVerify(exactly = 1) { coverExtractor.extractCoverIgnoringResult(any<Uri>(), any<File>()) }
  }

  @Test
  fun aUserChosenLocalCoverIsNeverReplaced() {
    every { coverSaver.hasUserChosenCover(any()) } returns true
    val scanner = coverScanner()
    val book = localBook()

    runBlocking {
      scanner.scan(listOf(book))
      scanner.scan(listOf(book))
    }

    coVerify(exactly = 0) { coverExtractor.extractCoverIgnoringResult(any<Uri>(), any<File>()) }
    coVerify(exactly = 0) { coverSaver.setBookCover(any(), any()) }
  }

  @Test
  fun cloudBooksGetNoDrawnCoverAndNeverReadRemoteFiles() {
    val scanner = coverScanner()
    val book = book("cloud://quark/account/book")
    runBlocking { scanner.scan(listOf(book)) }
    coVerify(exactly = 0) { coverExtractor.extractCoverIgnoringResult(any<Uri>(), any<File>()) }
    // a streamed book shows the ui placeholder instead of a cover drawn from
    // its name
    coVerify(exactly = 0) { coverSaver.save(any(), any(), any()) }
  }

  @Test
  fun anExistingCoverOfACloudBookIsPreserved() {
    val cover = File(tmp, "drawn-cover.png").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
    val scanner = coverScanner()
    val book = book(id = "cloud://quark/account/book", cover = cover)

    runBlocking { scanner.scan(listOf(book)) }

    coVerify(exactly = 0) { coverSaver.clearCover(book.id) }
  }

  @Test
  fun aStreamedBookWithoutArtworkGetsNoDrawnCover() {
    val scanner = coverScanner()
    val book = remoteBook()

    runBlocking { scanner.scan(listOf(book)) }

    coVerify(exactly = 0) { coverSaver.save(any(), any(), any()) }
  }

  @Test
  fun aFolderPictureOfAStreamedBookIsKept() {
    val cover = File(tmp, "folder-picture.png").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
    val scanner = coverScanner()
    val book = remoteBook(cover = cover)

    runBlocking { scanner.scan(listOf(book)) }

    // a real picture is artwork, not a drawn placeholder
    coVerify(exactly = 0) { coverSaver.clearCover(any()) }
  }

  @Test
  fun anExistingGeneratedCoverOfAStreamedBookIsPreserved() {
    val cover = File(tmp, "drawn-remote-cover.png").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
    every { coverSaver.hasGeneratedCover(any()) } returns true
    val scanner = coverScanner()
    val book = remoteBook(cover = cover)

    runBlocking { scanner.scan(listOf(book)) }

    coVerify(exactly = 0) { coverSaver.clearCover(book.id) }
  }

  @Test
  fun localBooksStillGetADrawnCover() {
    val scanner = coverScanner()
    val book = localBook()

    runBlocking { scanner.scan(listOf(book)) }

    coVerify(exactly = 1) { coverSaver.save(book.id, any(), any()) }
    coVerify(exactly = 1) { coverSaver.markGeneratedCover(book.id) }
  }

  private fun remoteBook(cover: File? = null): Book = book(id = "https://nas.local/books/one", cover = cover)

  private fun localBook(): Book = book(id = "content://books/local")

  private fun book(
    id: String,
    cover: File? = null,
  ): Book {
    val chapters = listOf(
      Chapter(
        id = ChapterId("$id/1.mp3"),
        duration = 5.minutes.inWholeMilliseconds,
        fileLastModified = Instant.EPOCH,
        markData = listOf(MarkData(startMs = 0L, name = "Chapter 1")),
        name = "name",
        fileSize = 0,
      ),
    )
    return Book(
      content = BookContent(
        author = Uuid.random().toString(),
        name = "Book",
        positionInChapter = 0L,
        playbackSpeed = 1F,
        addedAt = Instant.EPOCH,
        chapters = chapters.map { it.id },
        cover = cover,
        currentChapter = chapters.first().id,
        isActive = true,
        lastPlayedAt = Instant.EPOCH,
        skipSilence = false,
        id = BookId(id),
        gain = 0F,
        genre = null,
        narrator = null,
        series = null,
        part = null,
      ),
      chapters = chapters,
    )
  }

  @IgnorableReturnValue
  private suspend fun CoverExtractor.extractCoverIgnoringResult(
    input: Uri,
    outputFile: File,
  ): Boolean = extractCover(input, outputFile)
}
