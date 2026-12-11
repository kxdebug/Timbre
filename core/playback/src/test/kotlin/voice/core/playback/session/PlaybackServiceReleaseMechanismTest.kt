package voice.core.playback.session

import androidx.media3.common.MediaItem
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainCoroutineDispatcher
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.CoroutineContext
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Controlled JVM mechanism checks; these do not claim Android service/Room reproduction. */
@RunWith(AndroidJUnit4::class)
class PlaybackServiceReleaseMechanismTest {
  @Test
  fun `PB01 inline persistence is a healthy release control`() {
    Fixture(suspendPersistence = false).use { fixture ->
      val _ = fixture.releaseOnMain().get(2, TimeUnit.SECONDS)
      fixture.assertReleased()
    }
  }

  @Test
  fun `PB01 background persistence completion lets the release main queue continue`() {
    Fixture(suspendPersistence = true).use { fixture ->
      val release = fixture.releaseOnMain()
      assertTrue(fixture.persistEntered.await(2, TimeUnit.SECONDS), "prerequisite: real PositionUpdater must enter the repository write")
      val heartbeat = CountDownLatch(1)
      val _ = fixture.main.submit { heartbeat.countDown() }
      fixture.allowPersistence.countDown()
      assertTrue(
        fixture.persistBodyDone.await(2, TimeUnit.SECONDS),
        "prerequisite: background persistence body must finish before inspecting the main queue",
      )

      val responsive = heartbeat.await(2, TimeUnit.SECONDS)
      val stack = fixture.main.workerStack()
      if (!responsive) {
        assertTrue(
          stack.contains("PlaybackService") && stack.contains("runBlocking"),
          "a timeout without the production blocking frames is inconclusive:\n$stack",
        )
      }
      assertTrue(
        responsive,
        "PB01 background persistence completed but the production release blocked its continuation and the main heartbeat:\n$stack",
      )
      val _ = release.get(2, TimeUnit.SECONDS)
      fixture.assertReleased()
    }
  }

  private class Fixture(suspendPersistence: Boolean) : AutoCloseable {
    val main = ImmediateSingleThreadDispatcher()
    private val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
      Thread(runnable, "pb01-persistence-test").apply {
        isDaemon =
          true
      }
    }
    private val io = ioExecutor.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + main)
    val persistEntered = CountDownLatch(1)
    val allowPersistence = CountDownLatch(1)
    val persistBodyDone = CountDownLatch(1)
    private val savedPosition = AtomicLong(-1)
    private val resourcesReleased = CountDownLatch(1)
    private var releaseCall: Future<*>? = null
    private val bookId = BookId("file:///pb01-mechanism/book")
    private val chapterId = ChapterId("file:///pb01-mechanism/one.wav")
    private val currentItem = MediaItem.Builder()
      .setMediaId(Json.encodeToString(MediaId.serializer(), MediaId.Chapter(bookId, chapterId)))
      .setUri(chapterId.value)
      .build()
    private val player = mockk<VoicePlayer>(relaxed = true) {
      every { currentMediaItem } returns currentItem
      every { currentPosition } returns 10_000L
      every { duration } returns 180_000L
      every { isCurrentMediaItemLive } returns false
    }
    private val session = mockk<MediaLibrarySession>(relaxed = true) {
      every { release() } answers { resourcesReleased.countDown() }
    }
    private val repository = mockk<BookRepository> {
      coEvery { updatePlaybackPosition(bookId, chapterId, 10_000L, true) } coAnswers {
        persistEntered.countDown()
        if (suspendPersistence) {
          withContext(io) {
            check(allowPersistence.await(5, TimeUnit.SECONDS)) { "PB01 persistence fixture watchdog expired" }
            savedPosition.set(10_000L)
            persistBodyDone.countDown()
          }
        } else {
          savedPosition.set(10_000L)
          persistBodyDone.countDown()
        }
      }
    }
    private val updater = PositionUpdater(
      bookRepo = repository,
      onlinePlaybackCatalog = mockk(relaxed = true),
      dispatcherProvider = DispatcherProvider(main, io, main.immediate),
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

    fun releaseOnMain(): Future<*> = main.submit {
      val _ = PlaybackService::class.java.getDeclaredMethod("release").apply { isAccessible = true }.invoke(service)
    }.also { releaseCall = it }

    fun assertReleased() {
      assertTrue(resourcesReleased.await(2, TimeUnit.SECONDS), "player/session teardown must finish after the position is stored")
      assertEquals(10_000L, savedPosition.get(), "release must persist the snapshot instead of skipping the write")
      verify(exactly = 1) { player.release() }
      verify(exactly = 1) { session.release() }
    }

    override fun close() {
      allowPersistence.countDown()
      releaseCall?.takeUnless { it.isDone }?.let { val _ = it.cancel(true) }
      scope.cancel()
      updater.release()
      io.close()
      try {
        assertTrue(ioExecutor.awaitTermination(5, TimeUnit.SECONDS), "PB01 fixture must release its persistence worker")
      } finally {
        main.close()
      }
    }
  }

  private class ImmediateSingleThreadDispatcher :
    MainCoroutineDispatcher(),
    AutoCloseable {
    private val worker = AtomicReference<Thread>()
    private val cleanupLock = Any()

    @Volatile private var cleaningUp = false
    private val executor = Executors.newSingleThreadExecutor { runnable ->
      Thread(runnable, "pb01-main-mechanism-test").apply {
        isDaemon = true
        worker.set(this)
      }
    }

    override val immediate: MainCoroutineDispatcher get() = this

    override fun isDispatchNeeded(context: CoroutineContext): Boolean = !cleaningUp && Thread.currentThread() !== worker.get()

    override fun dispatch(
      context: CoroutineContext,
      block: Runnable,
    ) {
      val runInline = synchronized(cleanupLock) {
        if (cleaningUp) {
          true
        } else {
          executor.execute(block)
          false
        }
      }
      if (runInline) block.run()
    }

    fun submit(block: () -> Unit): Future<*> = executor.submit(Runnable { block() })

    fun workerStack(): String = worker.get()?.stackTrace?.joinToString("\n").orEmpty()

    override fun close() {
      // The mechanism assertions have finished. Drain pending resumes here so
      // NonCancellable production cleanup cannot strand this test-only worker.
      val pending = synchronized(cleanupLock) {
        cleaningUp = true
        executor.shutdownNow()
      }
      pending.forEach { it.run() }
      assertTrue(executor.awaitTermination(2, TimeUnit.SECONDS), "PB01 fixture must not leave a blocked main worker")
    }
  }
}
