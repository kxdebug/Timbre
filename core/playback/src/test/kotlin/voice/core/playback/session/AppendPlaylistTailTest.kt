package voice.core.playback.session

import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import voice.core.data.Book
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.Chapter
import voice.core.data.ChapterId
import java.time.Instant

/**
 * The tail of a long playlist is appended in frame-sized batches so the
 * transition into the playback screen can render between them. These tests pin
 * the batching math and the overlap safety of two concurrent fillers.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AppendPlaylistTailTest {

  private val provider = MediaItemProvider(mockk(), mockk(), mockk(), mockk(), mockk(), mockk())

  // Unit tests run with returnDefaultValues, so Uri.parse would return null and
  // the compiler-inserted check inside toUri would throw. The item only keeps
  // the parsed uri, so a stub is enough.
  @Before
  fun stubUriParsing() {
    mockkStatic(Uri::class)
    every { Uri.parse(any()) } returns mockk()
  }

  @After
  fun restoreUriParsing() {
    unmockkStatic(Uri::class)
  }

  private fun bookWithChapters(count: Int): Book {
    val chapters = (1..count).map { index ->
      // A duration of 0 yields exactly one open-ended mark per chapter, which is
      // how a filename-only import stores chapters before the first playback.
      Chapter(ChapterId("c$index"), "C$index", 0L, Instant.EPOCH, 42L, emptyList())
    }
    val content = BookContent(
      id = BookId("b"),
      playbackSpeed = 1F,
      skipSilence = false,
      isActive = true,
      lastPlayedAt = Instant.EPOCH,
      author = null,
      name = "B",
      addedAt = Instant.EPOCH,
      chapters = chapters.map { it.id },
      currentChapter = chapters.first().id,
      positionInChapter = 0L,
      cover = null,
      gain = 0F,
      genre = null,
      narrator = null,
      series = null,
      part = null,
    )
    return Book(content, chapters)
  }

  /** A player whose item count grows as the test appends, like the real one does. */
  private fun player(
    initialCount: Int,
    batches: MutableList<Int>,
  ): Player {
    var count = initialCount
    return mockk(relaxUnitFun = true) {
      every { mediaItemCount } answers { count }
      every { addMediaItems(any(), any<List<MediaItem>>()) } answers {
        val items = secondArg<List<MediaItem>>()
        batches += items.size
        count += items.size
      }
    }
  }

  @Test
  fun `appends the tail in chunks that fit one frame`() = runTest {
    val batches = mutableListOf<Int>()
    val player = player(0, batches)
    provider.appendPlaylistTail(player, bookWithChapters(350))
    assertEquals(350, player.mediaItemCount)
    // chunked by PLAYLIST_APPEND_CHUNK = 100: three full batches plus the remainder
    assertEquals(listOf(100, 100, 100, 50), batches)
  }

  @Test
  fun `a playlist that is already full is left alone`() = runTest {
    val batches = mutableListOf<Int>()
    val player = player(3, batches)
    provider.appendPlaylistTail(player, bookWithChapters(3))
    assertEquals(3, player.mediaItemCount)
    assertEquals(emptyList<Int>(), batches)
    coVerify(exactly = 0) { player.addMediaItems(any(), any<List<MediaItem>>()) }
  }

  @Test
  fun `a playlist longer than the book is not shrunk`() = runTest {
    val batches = mutableListOf<Int>()
    val player = player(50, batches)
    provider.appendPlaylistTail(player, bookWithChapters(3))
    assertEquals(50, player.mediaItemCount)
    assertEquals(emptyList<Int>(), batches)
  }

  @Test
  fun `two concurrent fillers cover the tail once instead of twice`() = runTest {
    val book = bookWithChapters(60)
    val added = mutableListOf<String>()
    var count = 0
    val player = mockk<Player>(relaxUnitFun = true) {
      every { mediaItemCount } answers { count }
      every { addMediaItems(any(), any<List<MediaItem>>()) } answers {
        val items = secondArg<List<MediaItem>>()
        items.forEach { item -> added += item.mediaId }
        count += items.size
      }
    }
    val scope = this
    scope.launch(UnconfinedTestDispatcher(testScheduler)) {
      provider.appendPlaylistTail(player, book)
    }
    scope.launch(UnconfinedTestDispatcher(testScheduler)) {
      provider.appendPlaylistTail(player, book)
    }
    testScheduler.runCurrent()
    // every chapter landed exactly once: the count is read and written without
    // a suspension point in between, so the second filler starts where the
    // first stopped instead of appending over the same range
    assertEquals(60, count)
    assertEquals(60, added.size)
    assertEquals(60, added.distinct().size)
  }
}
