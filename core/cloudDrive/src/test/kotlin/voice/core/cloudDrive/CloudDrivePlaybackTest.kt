package voice.core.cloudDrive

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.PlaybackPosition
import voice.core.data.repo.BookContentRepo
import voice.core.data.repo.ChapterRepo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class CloudDrivePlaybackTest {
  private val contents = mutableMapOf<BookId, BookContent>()
  private val chapters = mutableMapOf<ChapterId, Chapter>()
  private val positions = mutableMapOf<BookId, PlaybackPosition>()
  private val library = mockk<CloudDriveLibrary> {
    every { bookId(any(), any()) } answers {
      BookId(CloudDriveUri.create("quark", firstArg(), secondArg()))
    }
  }
  private val contentRepo = mockk<BookContentRepo>()
  private val chapterRepo = mockk<ChapterRepo>()
  init {
    coEvery { contentRepo.get(any()) } answers { contents[firstArg()] }
    every { contentRepo.positionFlow(any()) } answers { flowOf(positions[firstArg()]) }
    coEvery { contentRepo.put(any(), any()) } answers { firstArg<BookContent>().let { contents[it.id] = it } }
    coEvery { contentRepo.publishPosition(any(), any(), any()) } answers {
      positions[firstArg()] = PlaybackPosition(secondArg(), thirdArg())
    }
    coEvery { chapterRepo.get(any()) } answers { chapters[firstArg()] }
    coEvery { chapterRepo.prefetch(any()) } returns Unit
    coEvery { chapterRepo.putAll(any()) } answers {
      firstArg<Collection<Chapter>>().forEach { chapters[it.id] = it }
    }
  }
  private val playback = CloudDrivePlayback(library, contentRepo, chapterRepo)
  private val folder = CloudDriveEntry("folder", "Book", true)
  private val first = CloudDriveEntry("first", "1.mp3", false)
  private val second = CloudDriveEntry("second", "2.mp3", false)
  private val tenth = CloudDriveEntry("tenth", "10.mp3", false)

  @Test fun preparesOnlyCurrentDirectoryAudioInNaturalOrder() = runTest {
    val book = playback.prepare("quark:user", folder, listOf(tenth, second, folder, CloudDriveEntry("text", "x.txt", false), first), second)
    assertEquals(listOf("1", "2", "10"), book.chapters.map { it.name })
    assertTrue(book.chapters.all { it.duration == 0L })
    assertEquals(book.chapters[1].id, book.content.currentChapter)
    assertEquals(1, contents.size)
  }

  @Test fun reloadingKeepsProgressSettingsAndKnownDurations() = runTest {
    val book = playback.prepare("quark:user", folder, listOf(second, first), second)
    contents[book.id] = book.content.copy(positionInChapter = 123L, playbackSpeed = 1.5F)
    positions.clear()
    chapters[book.currentChapter.id] = book.currentChapter.copy(duration = 500L)
    val resumed = playback.prepare("quark:user", folder.copy(name = "Renamed"), listOf(tenth, second, first), second)
    assertEquals(book.id, resumed.id)
    assertEquals(123L, resumed.content.positionInChapter)
    assertEquals(1.5F, resumed.content.playbackSpeed)
    assertEquals(500L, resumed.currentChapter.duration)
    assertEquals("Renamed", resumed.content.name)
    val switched = playback.prepare("quark:user", folder, listOf(first, second), first)
    assertEquals(0L, switched.content.positionInChapter)
    assertEquals(book.content.currentChapter, contents[book.id]!!.currentChapter)
    assertEquals(123L, contents[book.id]!!.positionInChapter)
    coVerify(exactly = 0) { contentRepo.publishPosition(any(), any(), any()) }
  }

  @Test fun liveProgressWinsAndFoldersHaveSeparatePlaylists() = runTest {
    val book = playback.prepare("quark:user", folder, listOf(first, second), second)
    positions[book.id] = PlaybackPosition(book.currentChapter.id, 345L)
    assertEquals(345L, playback.prepare("quark:user", folder, listOf(first, second), second).content.positionInChapter)
    val another = playback.prepare("quark:user", folder.copy(id = "other"), listOf(tenth), tenth)
    assertEquals(listOf("10"), another.chapters.map { it.name })
    assertEquals(2, contents.size)
    assertEquals(2, contents[book.id]!!.chapters.size)
  }

  @Test fun cancellingRealPreparationDuringChapterWritePreservesStoredAndLiveProgress() = runTest {
    val original = playback.prepare("quark:user", folder, listOf(first, second), second)
    contents[original.id] = original.content.copy(positionInChapter = 123L)
    positions[original.id] = PlaybackPosition(original.content.currentChapter, 345L)
    val writing = CompletableDeferred<Unit>()
    val releaseWrite = CompletableDeferred<Unit>()
    coEvery { chapterRepo.putAll(any()) } coAnswers {
      val values = firstArg<Collection<Chapter>>()
      val _ = writing.complete(Unit)
      releaseWrite.await()
      values.forEach { chapters[it.id] = it }
    }
    val preparation = async { playback.prepare("quark:user", folder, listOf(first, second, tenth), first) }
    writing.await()
    preparation.cancel()
    val _ = releaseWrite.complete(Unit)
    preparation.join()
    assertTrue(preparation.isCancelled)
    assertEquals(original.content.currentChapter, contents[original.id]!!.currentChapter)
    assertEquals(123L, contents[original.id]!!.positionInChapter)
    assertEquals(PlaybackPosition(original.content.currentChapter, 345L), positions[original.id])
    coVerify(exactly = 0) { contentRepo.publishPosition(any(), any(), any()) }
  }

  @Test fun rejectsSelectedAudioOutsideCurrentDirectoryWithoutWrites() = runTest {
    assertFailsWith<IllegalArgumentException> { playback.prepare("quark:user", folder, listOf(first), second) }
    assertTrue(contents.isEmpty())
    assertTrue(chapters.isEmpty())
  }
}
