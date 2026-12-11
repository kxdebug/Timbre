package voice.core.scanner

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import voice.core.common.PlaybackIoGate
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.repo.ChapterRepoImpl
import voice.core.documentfile.CachedDocumentFile
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class ChapterParserRegressionTest {

  @Test
  fun batchEndingInFailureNeverPublishesAnUnstoredChapter() = runTest {
    val persisted = ConcurrentHashMap<ChapterId, Chapter>()
    val repo = ChapterRepoImpl(
      mockk {
        coEvery { chapter(any()) } coAnswers { persisted[firstArg<ChapterId>()] }
        coEvery { chapters(any()) } coAnswers {
          firstArg<Collection<ChapterId>>().mapNotNull(persisted::get)
        }
        coEvery { insert(any()) } coAnswers {
          val chapter = firstArg<Chapter>()
          persisted[chapter.id] = chapter
        }
        coEvery { insertAll(any()) } coAnswers {
          firstArg<List<Chapter>>().forEach { persisted[it.id] = it }
        }
      },
    )
    val root = document("content://scanner.regression/tree/root/document/root", "Book", directory = true)
    val files = (1..500).map { index ->
      document("content://scanner.regression/tree/root/document/${index.toString().padStart(3, '0')}", "Chapter $index.mp3")
    }
    val parser = parser(repo) { file ->
      if (file.uri == files[19].uri) throw IOException("the last chapter of the first batch is unreadable")
      metadata(file.name()!!)
    }
    val publishedMissingIds = mutableSetOf<ChapterId>()
    var reports = 0

    val result = parser.parse(root, files) { report ->
      reports++
      publishedMissingIds += report.chapters.map { it.id }.filter { !persisted.containsKey(it) }
    }

    assertTrue(reports > 1)
    assertEquals(1, result.failedChapters)
    assertEquals(499, result.chapters.size)
    assertEquals(
      emptySet(),
      publishedMissingIds,
      "SCN-07: every published chapter must exist before book assembly can reference it",
    )
    assertTrue(result.chapters.all { persisted[it.id] == it }, "final book must be fully assemblable")
  }

  @Test
  fun opaqueSafIdsDoNotOverrideDisplayNameOrder() = runTest {
    val root = document("content://scanner.regression/tree/root/document/root", "Book", directory = true)
    val first = document("content://scanner.regression/tree/root/document/99", "Chapter 1.mp3")
    val second = document("content://scanner.regression/tree/root/document/10", "Chapter 2.mp3")
    val repo = mockk<voice.core.data.repo.ChapterRepo>(relaxed = true) {
      coEvery { this@mockk.get(any()) } returns null
    }

    val result = parser(repo) { metadata(it.name()!!) }.parse(root, listOf(second, first))

    assertEquals(listOf("Chapter 1.mp3", "Chapter 2.mp3"), result.chapters.map { it.name }, "SCN-08")
  }

  @Test
  fun nestedSafFoldersKeepTheirDisplayPathOrder() = runTest {
    val root = document("content://scanner.regression/tree/root/document/root", "Book", directory = true)
    val cd1 = document("content://scanner.regression/tree/root/document/900", "CD 1", directory = true)
    val cd2 = document("content://scanner.regression/tree/root/document/100", "CD 2", directory = true)
    val first = document("content://scanner.regression/tree/root/document/99", "Chapter 9.mp3")
    val second = document("content://scanner.regression/tree/root/document/10", "Chapter 1.mp3")
    coEvery { root.children() } returns listOf(cd2, cd1)
    coEvery { cd1.children() } returns listOf(first)
    coEvery { cd2.children() } returns listOf(second)
    val repo = mockk<voice.core.data.repo.ChapterRepo>(relaxed = true) {
      coEvery { this@mockk.get(any()) } returns null
    }

    val result = parser(repo) { metadata(it.name()!!) }.parse(root)

    assertEquals(listOf(first.uri, second.uri), result.chapters.map { Uri.parse(it.id.value) }, "SCN-08: CD 1 precedes CD 2")
  }

  private fun parser(
    repo: voice.core.data.repo.ChapterRepo,
    metadataFor: suspend (CachedDocumentFile) -> Metadata,
  ) = ChapterParser(
    chapterRepo = repo,
    mediaAnalyzer = mockk { coEvery { analyze(any()) } coAnswers { metadataFor(firstArg()) } },
    scanProgressReporter = ScanProgressReporter(),
    playbackIoGate = PlaybackIoGate(),
  )

  private fun document(
    uri: String,
    name: String,
    directory: Boolean = false,
  ): CachedDocumentFile = mockk {
    every { this@mockk.uri } returns Uri.parse(uri)
    every { filenameOnly } returns false
    every { error } returns null
    coEvery { this@mockk.name() } returns name
    coEvery { isDirectory() } returns directory
    coEvery { isFile() } returns !directory
    coEvery { children() } returns emptyList()
    coEvery { length() } returns 100L
    coEvery { lastModified() } returns 1_000L
  }

  private fun metadata(name: String) = Metadata(
    duration = 1_000,
    fileName = name,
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
