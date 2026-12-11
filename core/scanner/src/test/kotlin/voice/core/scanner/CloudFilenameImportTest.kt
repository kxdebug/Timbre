package voice.core.scanner

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import voice.core.common.PlaybackIoGate
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.MarkData
import voice.core.data.repo.ChapterRepo
import voice.core.documentfile.CachedDocumentFile
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(AndroidJUnit4::class)
class CloudFilenameImportTest {
  @Test fun stableIdsAreSortedByNamesWithoutResolvingAudio() = runTest {
    val files = listOf(file("a", "Chapter 10.mp3"), file("z", "Chapter 2.mp3"), file("m", "Chapter 1.mp3"))
    val repo = mockk<ChapterRepo>(relaxed = true)
    coEvery { repo.get(any()) } returns null
    val analyzer = mockk<MediaAnalyzer>()
    val result = parser(repo, analyzer).parse(file("folder", "Book", directory = true), files)
    assertEquals(listOf("Chapter 1", "Chapter 2", "Chapter 10"), result.chapters.map { it.name })
    assertEquals(listOf("m", "z", "a"), result.chapters.map { it.id.value.substringAfterLast('/') })
    assertEquals(listOf(0L, 0L, 0L), result.chapters.map { it.duration })
    coVerify(exactly = 0) { val _ = analyzer.analyze(any()) }
  }

  @Test fun renamedCachedFileRetainsHealedDurationAndProvidesBookMetadata() = runTest {
    val file = file("fid", "New name.mp3")
    val cached = Chapter(ChapterId(file.uri), "Old name", 100_000, Instant.EPOCH, 123, listOf(MarkData(0, "")))
    val repo = mockk<ChapterRepo>(relaxed = true)
    coEvery { repo.get(any()) } returns cached
    val analyzer = mockk<MediaAnalyzer>()
    val result = parser(repo, analyzer).parse(file("folder", "Book", directory = true), listOf(file))
    assertEquals("New name", result.chapters.single().name)
    assertEquals(100_000L, result.chapters.single().duration)
    assertEquals("New name", result.firstChapterMetadata?.fileName)
    coVerify(exactly = 0) { val _ = analyzer.analyze(any()) }
  }

  private fun parser(
    repo: ChapterRepo,
    analyzer: MediaAnalyzer,
  ) = ChapterParser(
    chapterRepo = repo,
    mediaAnalyzer = analyzer,
    scanProgressReporter = ScanProgressReporter(),
    playbackIoGate = PlaybackIoGate(),
  )

  private fun file(
    fid: String,
    name: String,
    directory: Boolean = false,
  ) = object : CachedDocumentFile {
    override val uri: Uri = Uri.parse("cloud://quark/account/$fid")
    override val filenameOnly = true
    override suspend fun children(): List<CachedDocumentFile> = emptyList()
    override suspend fun name() = name
    override suspend fun isDirectory() = directory
    override suspend fun isFile() = !directory
    override suspend fun length() = 123L
    override suspend fun lastModified() = 0L
  }
}
