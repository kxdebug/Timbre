package voice.core.playback

import io.mockk.coEvery
import kotlinx.coroutines.flow.MutableSharedFlow
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import voice.core.data.Book
import voice.core.data.BookId
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.repo.BookRepository
import voice.core.featureflag.MemoryFeatureFlag
import voice.core.online.OnlinePlaybackCatalog
import voice.core.playback.session.search.book
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class BookmarkPositionSnapshotRegressionTest {
  private val saved = book(
    id = BookId("file:///pui07-snapshot/book"),
    chapters = listOf("first", "second").map { name ->
      Chapter(ChapterId("file:///pui07-snapshot/$name.wav"), name, 30_000, Instant.EPOCH, 0, emptyList())
    },
  )
  private val live = LivePlaybackState(saved.id, saved.chapters.last().id, 12_000, false, 1f)

  @Test
  fun `PUI07 explicit bookmark snapshot overlays live position with persistence experiment disabled`(): Unit = runTest {
    val subject = resolver(live)
    val snapshot = checkNotNull(subject.bookAtPlaybackPosition(saved.id))
    assertEquals(live.chapterId, snapshot.content.currentChapter)
    assertEquals(12_000L, snapshot.content.positionInChapter)
    assertEquals(saved, subject.book(saved.id), "ordinary resolver keeps its existing persisted-book contract")
  }

  @Test
  fun `PUI07 another book cannot supply a bookmark position`(): Unit = runTest {
    assertSame(saved, resolver(live.copy(bookId = BookId("file:///different-book"))).bookAtPlaybackPosition(saved.id))
  }

  @Test
  fun `PUI07 a removed chapter cannot enter the bookmark snapshot`(): Unit = runTest {
    assertSame(saved, resolver(live.copy(chapterId = ChapterId("file:///removed.wav"))).bookAtPlaybackPosition(saved.id))
  }

  @Test
  fun `PUI07 no live session falls back to the persisted book`(): Unit = runTest {
    assertSame(saved, resolver(null).bookAtPlaybackPosition(saved.id))
  }

  @Test
  fun `PUI07 an unavailable live position cannot enter the bookmark snapshot`(): Unit = runTest {
    assertSame(saved, resolver(live.copy(positionMs = -1)).bookAtPlaybackPosition(saved.id))
  }

  @Test
  fun `PUI07 metadata loading cannot move the position captured for a bookmark`(): Unit = runTest {
    val entered = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()
    var current = live
    val player = mockk<PlayerController> {
      coEvery { livePlaybackState(saved.id) } answers { current }
    }
    val repository = mockk<BookRepository> {
      coEvery { get(saved.id) } coAnswers {
        val _ = entered.complete(Unit)
        release.await()
        saved
      }
    }
    val subject = resolver(player, repository)
    val snapshot = async { subject.bookAtPlaybackPosition(saved.id) }
    runCurrent()
    entered.await()
    current = live.copy(positionMs = 20_000)
    val _ = release.complete(Unit)
    assertEquals(12_000L, snapshot.await()?.content?.positionInChapter)
  }

  private fun resolver(snapshot: LivePlaybackState?): CurrentBookResolver = resolver(
    player = mockk { coEvery { livePlaybackState(saved.id) } returns snapshot },
    repository = mockk { coEvery { get(saved.id) } returns saved },
  )

  private fun resolver(
    player: PlayerController,
    repository: BookRepository,
  ): CurrentBookResolver = CurrentBookResolver(
    bookRepository = repository,
    playerController = player,
    onlinePlaybackCatalog = mockk<OnlinePlaybackCatalog>(relaxed = true) {
      every { sessionResets } returns MutableSharedFlow<String>()
    },
    currentBookStore = MemoryDataStore<BookId?>(saved.id),
    experimentalPlaybackPersistenceFeatureFlag = MemoryFeatureFlag(false),
  )
}
