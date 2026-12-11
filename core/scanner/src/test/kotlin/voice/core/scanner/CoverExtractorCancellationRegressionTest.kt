package voice.core.scanner

import android.app.Application
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.source.BaseMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.SinglePeriodTimeline
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.upstream.Allocator
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import voice.core.scanner.matroska.MatroskaCoverExtractor
import voice.core.webdav.testWebDavDataSourceFactory
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class CoverExtractorCancellationRegressionTest {
  @get:Rule
  val temporaryFolder = TemporaryFolder()

  @Test
  fun cancellingPendingMetadataReleasesSourceAndPeriodBeforePreparationCompletes(): Unit = runBlocking {
    exercise(Outcome.CANCEL)
  }

  @Test
  fun control_successfulMetadataWithoutArtworkReleasesSourceAndPeriod(): Unit = runBlocking {
    exercise(Outcome.SUCCESS)
  }

  @Test
  fun control_explicitPreparationFailureReleasesSourceAndPeriod(): Unit = runBlocking {
    exercise(Outcome.FAILURE)
  }

  private suspend fun exercise(outcome: Outcome): Unit = kotlinx.coroutines.coroutineScope {
    val context = ApplicationProvider.getApplicationContext<Application>()
    val source = PendingSource()
    // The production field is inferred as DefaultMediaSourceFactory, not its Factory interface.
    val factory = mockk<DefaultMediaSourceFactory> {
      every { createMediaSource(any()) } returns source
    }
    val dataSourceFactory = testWebDavDataSourceFactory(context)
    val extractor = CoverExtractor(
      context,
      MatroskaCoverExtractor(context, dataSourceFactory),
      dataSourceFactory,
    )
    CoverExtractor::class.java.getDeclaredField("mediaSourceFactory")
      .apply { isAccessible = true }
      .set(extractor, factory)
    val output = temporaryFolder.newFile("$outcome.jpg")
    val retrieval = async(Dispatchers.Default) {
      runCatching { extractor.extractCover(INPUT, output) }
    }
    try {
      source.awaitPreparation()
      assertFalse(retrieval.isCompleted, "The real retriever must still be awaiting preparation")
      assertEquals(0, source.periodReleaseCount.get())
      assertEquals(0, source.sourceReleaseCount.get())
      when (outcome) {
        Outcome.CANCEL -> {
          withTimeout(5_000) { retrieval.cancelAndJoin() }
          assertTrue(retrieval.isCancelled)
          assertEquals(0, source.preparedCallbackCount.get(), "No completion may rescue cancellation")
          source.awaitRelease("Cancellation must release resources before preparation is allowed to finish")
          assertEquals(0, source.preparedCallbackCount.get(), "Preparation must remain blocked through the release oracle")
        }
        Outcome.SUCCESS -> {
          source.finish(Outcome.SUCCESS)
          val result = withTimeout(5_000) { retrieval.await() }
          assertTrue(result.isSuccess)
          assertFalse(result.getOrThrow(), "Empty track groups successfully contain no artwork")
          source.awaitRelease("Successful preparation must release resources")
          assertEquals(1, source.preparedCallbackCount.get())
        }
        Outcome.FAILURE -> {
          source.finish(Outcome.FAILURE)
          val result = withTimeout(5_000) { retrieval.await() }
          assertTrue(
            generateSequence(result.exceptionOrNull()) {
              it.cause
            }.any { it === source.failure },
            "The injected failure must remain in the recovered exception chain",
          )
          source.awaitRelease("A reported preparation failure must release resources")
          assertEquals(0, source.preparedCallbackCount.get())
        }
      }
      assertEquals(1, source.periodReleaseCount.get())
      assertEquals(1, source.sourceReleaseCount.get())
    } finally {
      withContext(NonCancellable) {
        // This happens after the cancellation oracle, including on the expected red implementation.
        source.finish(Outcome.SUCCESS)
        withTimeout(5_000) { retrieval.cancelAndJoin() }
        source.awaitRelease("Cleanup must release the pending real Media3 retrieval")
        source.awaitWorkerExit()
        println(
          "cover-retriever cleanup; outcome=$outcome; periodReleases=${source.periodReleaseCount.get()}; sourceReleases=${source.sourceReleaseCount.get()}; preparedCallbacks=${source.preparedCallbackCount.get()}; workerStopped=true",
        )
      }
    }
  }

  private enum class Outcome { CANCEL, SUCCESS, FAILURE }

  private class PendingSource : BaseMediaSource() {
    val failure = IllegalStateException("controlled cover metadata preparation failure")
    val periodReleaseCount = AtomicInteger()
    val sourceReleaseCount = AtomicInteger()
    val preparedCallbackCount = AtomicInteger()
    private val preparationEntered = CountDownLatch(1)
    private val periodReleased = CountDownLatch(1)
    private val sourceReleased = CountDownLatch(1)
    private val requestedOutcome = AtomicReference<Outcome?>()
    private val delivered = AtomicBoolean()
    private val released = AtomicBoolean()

    @Volatile private var workerHandler: Handler? = null

    @Volatile private var workerThread: Thread? = null
    private var callback: MediaPeriod.Callback? = null
    private val period = mockk<MediaPeriod> {
      every { prepare(any(), any()) } answers {
        callback = firstArg()
        preparationEntered.countDown()
        deliverOutcome()
      }
      every { maybeThrowPrepareError() } just Runs
      every { trackGroups } returns TrackGroupArray.EMPTY
      every { continueLoading(any()) } answers { throw failure }
    }

    override fun getMediaItem(): MediaItem = MediaItem.fromUri(INPUT)

    override fun prepareSourceInternal(mediaTransferListener: TransferListener?) {
      workerThread = Thread.currentThread()
      workerHandler = Handler(checkNotNull(Looper.myLooper()))
      refreshSourceInfo(SinglePeriodTimeline(1_000_000L, true, false, false, null, mediaItem))
    }

    override fun maybeThrowSourceInfoRefreshError(): Unit = Unit

    override fun createPeriod(
      id: MediaSource.MediaPeriodId,
      allocator: Allocator,
      startPositionUs: Long,
    ): MediaPeriod = period

    override fun releasePeriod(mediaPeriod: MediaPeriod) {
      check(mediaPeriod === period)
      periodReleaseCount.incrementAndGet()
      periodReleased.countDown()
    }

    override fun releaseSourceInternal() {
      released.set(true)
      sourceReleaseCount.incrementAndGet()
      sourceReleased.countDown()
    }

    fun finish(outcome: Outcome) {
      requestedOutcome.set(outcome)
      // Do not block Media3's worker; close() must be able to enqueue and process release.
      workerHandler?.post { deliverOutcome() }
    }

    private fun deliverOutcome() {
      if (released.get()) return
      val currentCallback = callback ?: return
      val outcome = requestedOutcome.get() ?: return
      if (!delivered.compareAndSet(false, true)) return
      when (outcome) {
        Outcome.SUCCESS -> {
          preparedCallbackCount.incrementAndGet()
          currentCallback.onPrepared(period)
        }
        // A real Media3 handler message observes this exception and reports/release handles it.
        Outcome.FAILURE -> currentCallback.onContinueLoadingRequested(period)
        Outcome.CANCEL -> error("Cancellation must be driven by the calling coroutine")
      }
    }

    fun awaitPreparation() {
      assertTrue(preparationEntered.await(5, TimeUnit.SECONDS), "The real Media3 retriever must enter MediaPeriod.prepare")
    }

    fun awaitRelease(message: String) {
      val sourceWasReleased = sourceReleased.await(5, TimeUnit.SECONDS)
      assertTrue(sourceWasReleased && periodReleased.count == 0L, message)
    }

    fun awaitWorkerExit() {
      // Each test owns one retrieval; joining also waits for Media3's removeWorker/quit tail.
      val thread = checkNotNull(workerThread)
      thread.join(5_000)
      assertFalse(thread.isAlive, "Cleanup must not leave the real metadata worker running")
    }
  }

  private companion object {
    val INPUT: Uri = Uri.parse("content://cover.cancellation.test/book/chapter.mp3")
  }
}
