package voice.core.playback.session

import androidx.media3.common.MediaItem
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.junit.Test
import org.junit.runner.RunWith
import voice.core.common.DispatcherProvider
import voice.core.data.BookId
import voice.core.data.ChapterId
import voice.core.data.repo.BookRepository
import voice.core.featureflag.MemoryFeatureFlag
import voice.core.playback.player.VoicePlayer
import voice.core.playback.playstate.PlayStateManager
import voice.core.playback.playstate.PositionUpdater
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Additional controlled checks; the original two PB01 mechanism oracles stay unchanged. */
@RunWith(AndroidJUnit4::class)
class PlaybackServiceTeardownRegressionTest {
  @Test
  fun `PB01 release returns before persistence and frees resources after it finishes`() = runTest {
    val fixture = Fixture(StandardTestDispatcher(testScheduler))
    try {
      fixture.release()
      assertTrue(fixture.persistEntered.isCompleted, "the undispatched release must capture the active position")
      assertFalse(fixture.persistenceAllowed.isCompleted)
      fixture.assertResourcesRetained()

      val heartbeat = CompletableDeferred<Unit>()
      launch { val _ = heartbeat.complete(Unit) }
      runCurrent()
      assertTrue(heartbeat.isCompleted, "the same dispatcher must keep processing work while persistence is suspended")
      fixture.assertResourcesRetained()

      fixture.allowPersistence()
      runCurrent()
      fixture.assertFinished(positionSaved = true)
    } finally {
      fixture.allowPersistence()
      runCurrent()
      fixture.close()
    }
  }

  @Test
  fun `PB01 cancelling the playback scope does not abandon the final save`() = runTest {
    val fixture = Fixture(StandardTestDispatcher(testScheduler))
    try {
      fixture.release()
      assertTrue(fixture.persistEntered.isCompleted)
      fixture.cancelPlaybackScope()
      runCurrent()
      fixture.assertResourcesRetained()

      fixture.allowPersistence()
      runCurrent()
      fixture.assertFinished(positionSaved = true)
    } finally {
      fixture.allowPersistence()
      runCurrent()
      fixture.close()
    }
  }

  @Test
  fun `PB01 repeated release cannot duplicate a pending or completed teardown`() = runTest {
    val fixture = Fixture(StandardTestDispatcher(testScheduler))
    try {
      fixture.release()
      fixture.release()
      fixture.assertResourcesRetained()
      fixture.allowPersistence()
      runCurrent()
      fixture.release()
      runCurrent()

      fixture.assertFinished(positionSaved = true)
      coVerify(exactly = 1) {
        fixture.repository.updatePlaybackPosition(any(), any(), any(), any())
      }
    } finally {
      fixture.allowPersistence()
      runCurrent()
      fixture.close()
    }
  }

  @Test
  fun `PB01 persistence failure still releases every resource`() = runTest {
    val fixture = Fixture(StandardTestDispatcher(testScheduler), persistenceFailure = IOException("write failed"))
    try {
      fixture.release()
      fixture.assertResourcesRetained()
      fixture.allowPersistence()
      runCurrent()
      fixture.assertFinished(positionSaved = false)
    } finally {
      fixture.allowPersistence()
      runCurrent()
      fixture.close()
    }
  }

  @Test
  fun `PB01 a cancelled persistence operation still releases every resource`() = runTest {
    val fixture = Fixture(StandardTestDispatcher(testScheduler), persistenceFailure = CancellationException("write cancelled"))
    try {
      fixture.release()
      fixture.assertResourcesRetained()
      fixture.allowPersistence()
      runCurrent()
      fixture.assertFinished(positionSaved = false)
    } finally {
      fixture.allowPersistence()
      runCurrent()
      fixture.close()
    }
  }

  @Test
  fun `PB01 cleanup failures do not skip later resources or playback scope cancellation`() = runTest {
    val fixture = Fixture(StandardTestDispatcher(testScheduler), failResourceRelease = true)
    try {
      fixture.release()
      fixture.allowPersistence()
      runCurrent()
      fixture.assertFinished(positionSaved = true)
    } finally {
      fixture.allowPersistence()
      runCurrent()
      fixture.close()
    }
  }

  private class Fixture(
    private val dispatcher: CoroutineDispatcher,
    private val persistenceFailure: Exception? = null,
    private val failResourceRelease: Boolean = false,
  ) {
    private val playbackJob = SupervisorJob()
    private val scope = CoroutineScope(playbackJob + dispatcher)
    val persistEntered = CompletableDeferred<Unit>()
    val persistenceAllowed = CompletableDeferred<Unit>()
    private val events = mutableListOf<String>()
    private var savedPosition = -1L
    private val bookId = BookId("file:///pb01-teardown/book")
    private val chapterId = ChapterId("file:///pb01-teardown/one.wav")
    private val currentItem = MediaItem.Builder()
      .setMediaId(Json.encodeToString(MediaId.serializer(), MediaId.Chapter(bookId, chapterId)))
      .setUri(chapterId.value)
      .build()
    private val player = mockk<VoicePlayer>(relaxed = true) {
      every { currentMediaItem } returns currentItem
      every { currentPosition } returns 10_000L
      every { duration } returns 180_000L
      every { isCurrentMediaItemLive } returns false
      every { removeListener(any()) } answers { resourceRelease("updater") }
      every { release() } answers { resourceRelease("player") }
    }
    private val session = mockk<MediaLibrarySession>(relaxed = true) {
      every { release() } answers { resourceRelease("session") }
    }
    val repository = mockk<BookRepository> {
      coEvery { updatePlaybackPosition(bookId, chapterId, 10_000L, true) } coAnswers {
        val _ = persistEntered.complete(Unit)
        persistenceAllowed.await()
        events += "persistence-finished"
        persistenceFailure?.let { throw it }
        savedPosition = 10_000L
      }
    }
    private val updater = PositionUpdater(
      bookRepo = repository,
      onlinePlaybackCatalog = mockk(relaxed = true),
      dispatcherProvider = DispatcherProvider(dispatcher, dispatcher, dispatcher),
      scope = scope,
      playStateManager = PlayStateManager(),
      experimentalPlaybackPersistenceFeatureFlag = MemoryFeatureFlag(false),
    ).apply { attachTo(player) }
    private val service = PlaybackService().apply {
      this.scope = this@Fixture.scope
      this.player = this@Fixture.player
      this.session = this@Fixture.session
      positionUpdater = updater
    }

    private fun resourceRelease(name: String) {
      events += name
      if (failResourceRelease) throw IllegalStateException("$name release failed")
    }

    suspend fun release(): Unit = withContext(dispatcher) {
      val _ = PlaybackService::class.java.getDeclaredMethod("release").apply { isAccessible = true }.invoke(service)
    }

    fun allowPersistence() {
      val _ = persistenceAllowed.complete(Unit)
    }

    fun cancelPlaybackScope() {
      scope.cancel()
    }

    fun assertResourcesRetained() {
      assertEquals(-1L, savedPosition)
      assertEquals(emptyList(), events)
      verify(exactly = 0) { player.release() }
      verify(exactly = 0) { session.release() }
    }

    fun assertFinished(positionSaved: Boolean) {
      assertEquals(if (positionSaved) 10_000L else -1L, savedPosition)
      assertEquals(listOf("persistence-finished", "updater", "player", "session"), events)
      verify(exactly = 1) { player.release() }
      verify(exactly = 1) { session.release() }
      assertTrue(playbackJob.isCancelled, "playback-owned work must be cancelled after resource release")
    }

    fun close() {
      scope.cancel()
    }
  }
}
