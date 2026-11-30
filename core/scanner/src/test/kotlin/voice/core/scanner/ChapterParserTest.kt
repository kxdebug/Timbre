package voice.core.scanner

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Before
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import voice.core.common.PlaybackIoGate
import voice.core.data.UNKNOWN_END_MS
import voice.core.data.isAudioFile
import voice.core.data.repo.ChapterRepoImpl
import voice.core.documentfile.CachedDocumentFile
import voice.core.documentfile.FileBasedDocumentFile
import voice.core.documentfile.nameWithoutExtension
import voice.core.documentfile.walk
import voice.core.webdav.MemoryDataStore
import voice.core.webdav.WebDavCredentialResolver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class ChapterParserTest {

  private val testFolder = TemporaryFolder()

  @Rule
  fun testFolder() = testFolder

  @Before
  fun setUp() {
    testFolder.create()
  }

  @Test
  fun parserSorts() = runTest {
    val audiobook = testFolder.newFolder("audiobook")
    testFolder.newFile("audiobook/Chapter 1.mp3")
    testFolder.newFile("audiobook/Chapter 2.mp3")
    testFolder.newFile("audiobook/Chapter 20.mp3")
    testFolder.newFile("audiobook/Chapter 3.mp3")
    testFolder.newFile("audiobook/Chapter 30.mp3")

    val chapterParser = ChapterParser(
      chapterRepo = ChapterRepoImpl(
        mockk {
          coEvery {
            chapter(any())
          } returns null
          coEvery {
            chapters(any())
          } returns emptyList()
          coEvery {
            insert(any())
          } just Runs
          coEvery {
            insertAll(any())
          } just Runs
        },
      ),
      mediaAnalyzer = mockk {
        coEvery {
          analyze(any())
        } coAnswers {
          val file = firstArg<CachedDocumentFile>()
          Metadata(
            duration = 1000,
            fileName = file.nameWithoutExtension(),
            artist = null,
            album = null,
            chapters = emptyList(),
            title = null,
            genre = null,
            narrator = null,
            series = null,
            part = null,
          )
        }
      },
      playbackIoGate = PlaybackIoGate(),
      filenameOnlyImportStore = MemoryDataStore(false),
      webDavCredentialResolver = mockk<WebDavCredentialResolver> {
        every { byUri(any()) } returns null
      },
      scanProgressReporter = ScanProgressReporter(),
    )
    assertEquals(
      expected = listOf(
        "Chapter 1",
        "Chapter 2",
        "Chapter 3",
        "Chapter 20",
        "Chapter 30",
      ),
      actual = chapterParser.parse(FileBasedDocumentFile(audiobook))
        .chapters
        .map { it.name },
    )
  }

  @Test
  fun reportsChaptersInOrderWhileParsing() = runTest {
    val audiobook = testFolder.newFolder("audiobook")
    repeat(45) { index ->
      testFolder.newFile("audiobook/Chapter ${index + 1}.mp3")
    }

    val reports = mutableListOf<ChapterParseResult>()
    val result = chapterParser().parse(FileBasedDocumentFile(audiobook)) { reports += it }

    assertEquals(expected = 45, actual = result.chapters.size)
    assertTrue(reports.size >= 2)
    assertEquals(expected = result.chapters, actual = reports.last().chapters)
    reports.forEach { report ->
      // every report is a sorted prefix of the final result, so a book that is
      // still importing can already be played starting at its first chapter
      assertEquals(expected = report.chapters.sorted(), actual = report.chapters)
      assertEquals(
        expected = report.chapters,
        actual = result.chapters.take(report.chapters.size),
      )
    }
  }

  @Test
  fun firstChapterOfABatchIsReportedBeforeTheBatchFinished() = runBlocking {
    // a hang here used to eat the whole ci budget instead of failing the test
    withTimeout(30_000) { firstChapterOfABatch() }
  }

  private suspend fun CoroutineScope.firstChapterOfABatch() {
    val audiobook = testFolder.newFolder("audiobook")
    testFolder.newFile("audiobook/Chapter 1.mp3")
    testFolder.newFile("audiobook/Chapter 2.mp3")

    // chapter 2 blocks in the analyzer; chapter 1 must still be published
    val releaseSecondChapter = CompletableDeferred<Unit>()
    val firstChapterReported = CompletableDeferred<ChapterParseResult>()
    val parser = ChapterParser(
      chapterRepo = ChapterRepoImpl(
        mockk {
          coEvery { chapter(any()) } returns null
          coEvery { chapters(any()) } returns emptyList()
          coEvery { insert(any()) } just Runs
          coEvery { insertAll(any()) } just Runs
        },
      ),
      mediaAnalyzer = mockk {
        coEvery { analyze(any()) } coAnswers {
          val file = firstArg<CachedDocumentFile>()
          if (file.name() == "Chapter 2.mp3") {
            releaseSecondChapter.await()
          }
          Metadata(
            duration = 1000,
            fileName = file.nameWithoutExtension(),
            artist = null,
            album = null,
            chapters = emptyList(),
            title = null,
            genre = null,
            narrator = null,
            series = null,
            part = null,
          )
        }
      },
      playbackIoGate = PlaybackIoGate(),
      filenameOnlyImportStore = MemoryDataStore(false),
      webDavCredentialResolver = mockk<WebDavCredentialResolver> {
        every { byUri(any()) } returns null
      },
      scanProgressReporter = ScanProgressReporter(),
    )

    val result = CompletableDeferred<ChapterParseResult>()
    // two io slots, so chapter 1 can finish while chapter 2 is stuck: with a
    // single slot the blocked analysis holds the only permit and chapter 1 is
    // never analyzed, which is exactly the deadlock this used to hang on
    val bookFile = FileBasedDocumentFile(audiobook)
    val audioFiles = bookFile.walk().filter { it.isAudioFile() }.toList()
    // real dispatchers: the parser uses Dispatchers.IO internally, and mixing
    // it with runTest's virtual time leaves the handshake below never resumed
    val parseJob = launch(Dispatchers.Default) {
      parser.parse(bookFile, audioFiles, Semaphore(2)) { report ->
        if (report.chapters.isNotEmpty()) {
          firstChapterReported.complete(report)
        }
      }.let { result.complete(it) }
    }

    // a listener at the import frontier gets the first chapter of the batch
    // while the remaining chapters of the batch are still being analyzed
    val report = firstChapterReported.await()
    assertTrue(releaseSecondChapter.isActive)
    assertEquals(expected = "Chapter 1", actual = report.chapters.single().name)

    releaseSecondChapter.complete(Unit)
    parseJob.join()
    assertEquals(expected = 2, actual = result.await().chapters.size)
  }

  @Test
  fun analyzesAsManyChaptersAtOnceAsTheImportParallelismAllows() = runBlocking {
    withTimeout(30_000) { concurrencyOfImport(parallelism = 3) }
  }

  @Test
  fun aSingleChapterAtATimeIsRespected() = runBlocking {
    withTimeout(30_000) { concurrencyOfImport(parallelism = 1) }
  }

  private suspend fun CoroutineScope.concurrencyOfImport(parallelism: Int) {
    val audiobook = testFolder.newFolder("audiobook")
    repeat(8) { index ->
      testFolder.newFile("audiobook/Chapter ${index + 1}.mp3")
    }

    val lock = Any()
    var active = 0
    var maxActive = 0
    val reachedTarget = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()

    val parser = ChapterParser(
      chapterRepo = ChapterRepoImpl(
        mockk {
          coEvery { chapter(any()) } returns null
          coEvery { chapters(any()) } returns emptyList()
          coEvery { insert(any()) } just Runs
          coEvery { insertAll(any()) } just Runs
        },
      ),
      mediaAnalyzer = mockk {
        coEvery { analyze(any()) } coAnswers {
          val file = firstArg<CachedDocumentFile>()
          synchronized(lock) {
            active++
            if (active > maxActive) {
              maxActive = active
            }
            if (active == parallelism) {
              reachedTarget.complete(Unit)
            }
          }
          try {
            // hold every analysis until the expected number of them is in
            // flight: a serial import never reaches it and fails on the
            // timeout instead of passing on a lucky interleaving
            release.await()
          } finally {
            synchronized(lock) { active-- }
          }
          Metadata(
            duration = 1000,
            fileName = file.nameWithoutExtension(),
            artist = null,
            album = null,
            chapters = emptyList(),
            title = null,
            genre = null,
            narrator = null,
            series = null,
            part = null,
          )
        }
      },
      playbackIoGate = PlaybackIoGate(),
      filenameOnlyImportStore = MemoryDataStore(false),
      webDavCredentialResolver = mockk<WebDavCredentialResolver> {
        every { byUri(any()) } returns null
      },
      scanProgressReporter = ScanProgressReporter(),
    )

    val bookFile = FileBasedDocumentFile(audiobook)
    val audioFiles = bookFile.walk().filter { it.isAudioFile() }.toList()
    val parsed = CompletableDeferred<ChapterParseResult>()
    val parseJob = launch(Dispatchers.Default) {
      parsed.complete(
        parser.parse(
          bookFile,
          audioFiles,
          Semaphore(ANALYSIS_PERMITS + COVER_PERMITS_RESERVED),
          analysisPermitsFor(parallelism),
        ),
      )
    }

    reachedTarget.await()
    release.complete(Unit)
    parseJob.join()
    assertEquals(expected = parallelism, actual = maxActive)
    // every chapter still lands in the book, no matter how many run at once
    assertEquals(expected = audioFiles.size, actual = parsed.await().chapters.size)
  }

  @Test
  fun `a filename only import never reads the files`() = runTest {
    val audiobook = testFolder.newFolder("filename-only")
    testFolder.newFile("filename-only/Chapter 1.mp3")
    // Any access fails the test: a filename-only import must not read the
    // file at all.
    val mediaAnalyzer = mockk<MediaAnalyzer> {
      coEvery { analyze(any()) } throws IllegalStateException("the file must not be analyzed")
    }

    val parser = ChapterParser(
      chapterRepo = ChapterRepoImpl(
        mockk {
          coEvery {
            chapter(any())
          } returns null
          coEvery {
            chapters(any())
          } returns emptyList()
          coEvery {
            insert(any())
          } just Runs
          coEvery {
            insertAll(any())
          } just Runs
        },
      ),
      mediaAnalyzer = mediaAnalyzer,
      playbackIoGate = PlaybackIoGate(),
      filenameOnlyImportStore = MemoryDataStore(true),
      webDavCredentialResolver = mockk<WebDavCredentialResolver> {
        every { byUri(any()) } returns mockk(relaxed = true)
      },
      scanProgressReporter = ScanProgressReporter(),
    )

    val chapter = parser.parse(FileBasedDocumentFile(audiobook)).chapters.single()

    assertEquals(expected = 0L, actual = chapter.duration)
    assertEquals(expected = "Chapter 1", actual = chapter.name)
    assertEquals(expected = UNKNOWN_END_MS, actual = chapter.chapterMarks.single().endMs)
  }

  private fun chapterParser(): ChapterParser {
    return ChapterParser(
      chapterRepo = ChapterRepoImpl(
        mockk {
          coEvery {
            chapter(any())
          } returns null
          coEvery {
            chapters(any())
          } returns emptyList()
          coEvery {
            insert(any())
          } just Runs
          coEvery {
            insertAll(any())
          } just Runs
        },
      ),
      mediaAnalyzer = mockk {
        coEvery {
          analyze(any())
        } coAnswers {
          val file = firstArg<CachedDocumentFile>()
          Metadata(
            duration = 1000,
            fileName = file.nameWithoutExtension(),
            artist = null,
            album = null,
            chapters = emptyList(),
            title = null,
            genre = null,
            narrator = null,
            series = null,
            part = null,
          )
        }
      },
      playbackIoGate = PlaybackIoGate(),
      filenameOnlyImportStore = MemoryDataStore(false),
      webDavCredentialResolver = mockk<WebDavCredentialResolver> {
        every { byUri(any()) } returns null
      },
      scanProgressReporter = ScanProgressReporter(),
    )
  }
}
