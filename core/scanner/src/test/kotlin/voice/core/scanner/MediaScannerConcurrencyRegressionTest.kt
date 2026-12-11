package voice.core.scanner

import androidx.core.net.toUri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import voice.core.common.PlaybackIoGate
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.folders.FolderType
import voice.core.data.repo.BookContentRepoImpl
import voice.core.data.repo.BookRepositoryImpl
import voice.core.data.repo.ChapterRepoImpl
import voice.core.data.repo.internals.AppDb
import voice.core.documentfile.FileBasedDocumentFactory
import voice.core.documentfile.FileBasedDocumentFile
import java.io.File
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.assertEquals

@RunWith(AndroidJUnit4::class)
class MediaScannerConcurrencyRegressionTest {
  @get:Rule
  val temporaryFolder = TemporaryFolder()

  @Test
  fun DATA02_scanCannotOverwriteANewerPersistedPlaybackPosition() = runBlocking {
    withTimeout(15_000) {
      val root = temporaryFolder.newFolder("book")
      val first = File(root, "1.mp3").apply { writeBytes(byteArrayOf(1)) }
      File(root, "2.mp3").writeBytes(byteArrayOf(2))
      val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDb::class.java)
        .allowMainThreadQueries().build()
      val releaseSnapshot = CompletableDeferred<Unit>()
      try {
        val contents = BookContentRepoImpl(db.bookContentDao())
        val chapters = ChapterRepoImpl(db.chapterDao())
        val books = BookRepositoryImpl(chapters, contents)
        val id = BookId(root.toUri())
        val chapterId = ChapterId(first.toUri())
        chapters.put(Chapter(chapterId, "Chapter 1", 100_000, Instant.ofEpochMilli(first.lastModified()), first.length(), emptyList()))
        contents.put(
          BookContent(
            id = id, playbackSpeed = 1F, skipSilence = false, isActive = true, lastPlayedAt = Instant.EPOCH,
            author = null, name = "Book", addedAt = Instant.EPOCH, chapters = listOf(chapterId), currentChapter = chapterId,
            positionInChapter = 10_000, cover = null, gain = 0F, genre = null, narrator = null, series = null, part = null,
          ),
        )
        val analyzer = mockk<MediaAnalyzer> {
          coEvery { analyze(any()) } returns Metadata(
            duration = 100_000, artist = null, album = null, title = null, fileName = "Chapter 2",
            chapters = emptyList(), genre = null, narrator = null, series = null, part = null,
          )
        }
        val realBookParser = BookParser(contents, analyzer, FileBasedDocumentFactory)
        val bookParser = spyk(realBookParser)
        val snapshotReady = CompletableDeferred<BookContent>()
        val intercepted = AtomicBoolean(false)
        coEvery { bookParser.parseAndStore(any(), any(), any()) } coAnswers {
          val result = callOriginal()
          if (firstArg<List<Chapter>>().size > 1 && intercepted.compareAndSet(false, true)) {
            snapshotReady.complete(result)
            releaseSnapshot.await()
          }
          result
        }
        val progress = ScanProgressReporter()
        val scanner = MediaScanner(
          contentRepo = contents,
          chapterParser = ChapterParser(
            chapterRepo = chapters,
            mediaAnalyzer = analyzer,
            scanProgressReporter = progress,
            playbackIoGate = PlaybackIoGate(),
          ),
          bookParser = bookParser,
          deviceHasPermissionBug = mockk(),
          scanProgressReporter = progress,
          playbackIoGate = PlaybackIoGate(),
        )
        val scan = launch(Dispatchers.Default) {
          scanner.scan(mapOf(FolderType.SingleFolder to listOf(FileBasedDocumentFile(root))))
        }
        assertEquals(10_000, snapshotReady.await().positionInChapter)
        books.updatePlaybackPosition(id, chapterId, 90_000, persist = true)
        assertEquals(90_000, contents.get(id)!!.positionInChapter, "new position committed before scanner resumes")
        releaseSnapshot.complete(Unit)
        scan.join()

        assertEquals(90_000, contents.get(id)!!.positionInChapter, "DATA-02: actual MediaScanner must use the latest state")
        assertEquals(90_000, db.bookContentDao().all().single { it.id == id }.positionInChapter)
        assertEquals(2, books.get(id)!!.chapters.size)
      } finally {
        releaseSnapshot.complete(Unit)
        db.close()
      }
    }
  }
}
