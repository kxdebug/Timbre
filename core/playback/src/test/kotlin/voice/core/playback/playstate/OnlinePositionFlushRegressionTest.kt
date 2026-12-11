package voice.core.playback.playstate

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Test
import org.junit.runner.RunWith
import voice.core.common.DispatcherProvider
import voice.core.data.BookId
import voice.core.data.ChapterId
import voice.core.data.repo.BookRepository
import voice.core.featureflag.MemoryFeatureFlag
import voice.core.online.OnlinePlaybackCatalog
import voice.core.online.OnlineUri
import voice.core.playback.session.MediaId
import java.io.IOException
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class OnlinePositionFlushRegressionTest {
  @Test
  fun `OL12 forced position update waits for the single book durable flush`(): Unit = runTest {
    val fixture = fixture()
    val entered = CompletableDeferred<Unit>()
    val commit = CompletableDeferred<Unit>()
    coEvery { fixture.catalog.flushPositions(fixture.id) } coAnswers {
      val _ = entered.complete(Unit)
      commit.await()
    }
    val flush = backgroundScope.async { fixture.subject.flushPositionNow(force = true) }
    runCurrent()
    assertTrue(entered.isCompleted, "the actual PositionUpdater must enter the catalog flush")
    assertFalse(flush.isCompleted, "the force boundary must remain pending while storage is pending")
    coVerify(exactly = 0) { fixture.repository.updatePlaybackPosition(any(), any(), any(), any()) }
    val _ = commit.complete(Unit)
    flush.await()
    coVerify(exactly = 1) { fixture.catalog.flushPositions(fixture.id) }
    coVerify(exactly = 1) { fixture.repository.updatePlaybackPosition(fixture.id, fixture.chapter, 12_000, true) }
  }

  @Test
  fun `OL12 ordinary ticks do not force catalog persistence`(): Unit = runTest {
    val fixture = fixture()
    fixture.subject.flushPositionNow(force = false)
    coVerify(exactly = 0) { fixture.catalog.flushPositions(any()) }
    coVerify(exactly = 1) { fixture.repository.updatePlaybackPosition(fixture.id, fixture.chapter, 12_000, any()) }
  }

  @Test
  fun `OL12 failed forced persistence remains visible to its caller`(): Unit = runTest {
    val fixture = fixture()
    coEvery { fixture.catalog.flushPositions(fixture.id) } throws IOException("OL12 controlled commit failure")
    assertFailsWith<IOException> { fixture.subject.flushPositionNow(force = true) }
  }

  private fun TestScope.fixture(): Fixture {
    val id = BookId(OnlineUri.buildBookUri("OL12Playback", "book"))
    val chapter = ChapterId(OnlineUri.build("OL12Playback", "book", "one"))
    val item = MediaItem.Builder()
      .setMediaId(Json.encodeToString(MediaId.serializer(), MediaId.Chapter(id, chapter)))
      .setUri(chapter.value)
      .build()
    val player = mockk<Player>(relaxed = true) {
      every { isCurrentMediaItemLive } returns false
      every { currentMediaItem } returns item
      every { currentPosition } returns 12_000L
      every { duration } returns C.TIME_UNSET
    }
    val repository = mockk<BookRepository>(relaxed = true)
    val catalog = mockk<OnlinePlaybackCatalog>(relaxed = true) {
      every { sessionResets } returns MutableSharedFlow<String>()
    }
    val dispatcher = StandardTestDispatcher(testScheduler)
    val subject = PositionUpdater(
      bookRepo = repository,
      onlinePlaybackCatalog = catalog,
      dispatcherProvider = DispatcherProvider(dispatcher, dispatcher, dispatcher),
      scope = backgroundScope,
      playStateManager = PlayStateManager(),
      experimentalPlaybackPersistenceFeatureFlag = MemoryFeatureFlag(false),
    )
    subject.attachTo(player)
    return Fixture(subject, repository, catalog, id, chapter)
  }

  private data class Fixture(
    val subject: PositionUpdater,
    val repository: BookRepository,
    val catalog: OnlinePlaybackCatalog,
    val id: BookId,
    val chapter: ChapterId,
  )
}
