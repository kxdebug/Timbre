package voice.core.online

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.runner.RunWith
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class OnlineCacheLifecycleRegressionTest {
  @Test
  fun ol06AppStartResumesAnExtensionJobWhenTheServerSwitchIsOff() = runTest {
    OnlineRegressionFixture(UnconfinedTestDispatcher(testScheduler)).use { fixture ->
      fixture.seed()
      fixture.jobs.updateData { listOf(OnlineCacheJob(fixture.bookId().value, 1)) }
      fixture.backend.audioHandler = { null }
      assertFalse(fixture.enabled.value)
      assertTrue(fixture.service.isConfigured(), "Arrangement: an enabled extension works without the server switch")
      val initializer = ResumeOnlineCachingOnAppStart(fixture.manager, fixture.enabled, fixture.dispatchers)

      initializer.onAppStart(ApplicationProvider.getApplicationContext<Application>())
      runCurrent()

      assertTrue(
        fixture.manager.states.value.containsKey(fixture.bookId().value),
        "OL-06: the app initializer skipped a persisted extension cache job because the server switch is off",
      )
    }
  }

  @Test
  fun ol07RemovingTheShelfEntryDoesNotLeaveItsCachedAudioBehind() = runBlocking {
    OnlineRegressionFixture().use { fixture ->
      fixture.seed()
      val audio = fixture.putAudio(fixture.ref("c1"))

      fixture.service.removeFromShelf("$REGRESSION_SOURCE::book")

      assertNull(fixture.service.shelfBook("$REGRESSION_SOURCE::book"))
      assertFalse(audio.exists(), "OL-07: the search removeFromShelf path left the offline audio orphaned")
    }
  }

  @Test
  fun ol08ManualCachingPromotesAnExistingPrefetchedChapterBeforeAutoCleanup() = runTest {
    OnlineRegressionFixture(UnconfinedTestDispatcher(testScheduler)).use { fixture ->
      fixture.seed(current = "c2")
      val ref = fixture.ref("c2")
      val file = fixture.putAudio(ref)
      fixture.fileCache.recordAuto(ref, file.length(), 1)
      assertNotNull(fixture.fileCache.autoIndex.entryFor(ref))

      fixture.manager.cacheUpcoming(fixture.bookId(), 1)
      runCurrent()
      val state = assertNotNull(fixture.manager.states.value[fixture.bookId().value])
      assertFalse(state.downloading)
      assertEquals(OnlineCacheStopReason.COMPLETED, state.stopReason)
      val _ = fixture.manager.clearAutoCached(fixture.bookId())

      assertTrue(file.isFile, "OL-08: clearing only automatic cache deleted a chapter that manual caching reported complete")
      assertNull(fixture.fileCache.autoIndex.entryFor(ref))
    }
  }

  @Test
  fun ol09WifiOnlyIsRecheckedAfterTheFirstChapterAndItsInterval() = runBlocking {
    val scheduler = TestCoroutineScheduler()
    MockWebServer().use { server ->
      server.start()
      repeat(2) { server.enqueue(MockResponse.Builder().code(200).body("audio").build()) }
      OnlineRegressionFixture(UnconfinedTestDispatcher(scheduler)).use { fixture ->
        fixture.seed()
        fixture.settings.updateData { it.copy(wifiOnly = true, chapterCount = 2, intervalSeconds = 120) }
        fixture.backend.audioHandler = { ResolvedStream(server.url("/audio/${it.chapterId}").toString()) }
        val run = async(UnconfinedTestDispatcher(scheduler)) { fixture.prefetcher.prefetchNext(fixture.ref("c1"), 2) }
        awaitOnlineRegression("The first prefetch chapter must be completely indexed") {
          fixture.fileCache.autoIndex.entryFor(fixture.ref("c2")) != null
        }
        // A runTest worker advances virtual delays while real IO is pending.
        // This clock advances only after the setting change, never in that IO wait.
        assertEquals(0L, scheduler.currentTime, "Arrangement: the 120s interval has not elapsed")
        assertFalse(run.isCompleted, "Arrangement: the second chapter has not finished before the network change")
        assertEquals(1, fixture.backend.audioCalls.get(), "Arrangement: only c2 has resolved before the network change")
        assertEquals(1, server.requestCount)

        fixture.metered = true
        scheduler.advanceTimeBy(120_000)
        scheduler.runCurrent()
        val result = kotlinx.coroutines.withTimeout(5_000) { run.await() }

        assertEquals(1, result.stored, "OL-09: the second chapter was downloaded after the connection became metered")
        assertEquals(OnlinePrefetchSkip.METERED, result.skip)
        assertEquals(1, fixture.backend.audioCalls.get())
        assertEquals(1, server.requestCount, "No c3 HTTP request after the connection became metered")
        assertFalse(fixture.fileCache.isCached(fixture.ref("c3")))
      }
    }
  }

  @Test
  fun ol09DisablingPrefetchDuringTheIntervalStopsTheRemainingChapter() = runBlocking {
    val scheduler = TestCoroutineScheduler()
    MockWebServer().use { server ->
      server.start()
      repeat(2) { server.enqueue(MockResponse.Builder().code(200).body("audio").build()) }
      OnlineRegressionFixture(UnconfinedTestDispatcher(scheduler)).use { fixture ->
        fixture.seed()
        fixture.settings.updateData { it.copy(chapterCount = 2, intervalSeconds = 120) }
        fixture.backend.audioHandler = { ResolvedStream(server.url("/audio/${it.chapterId}").toString()) }
        val run = async(UnconfinedTestDispatcher(scheduler)) { fixture.prefetcher.prefetchNext(fixture.ref("c1"), 2) }
        awaitOnlineRegression("The first prefetch chapter must finish before settings change") {
          fixture.fileCache.autoIndex.entryFor(fixture.ref("c2")) != null
        }
        assertEquals(0L, scheduler.currentTime, "Arrangement: the 120s interval has not elapsed")
        assertFalse(run.isCompleted, "Arrangement: the second chapter has not finished before disabling")
        assertEquals(1, fixture.backend.audioCalls.get(), "Arrangement: only c2 has resolved before disabling")
        assertEquals(1, server.requestCount)

        fixture.settings.updateData { it.copy(enabled = false) }
        assertFalse(fixture.settings.value.enabled)
        scheduler.advanceTimeBy(120_000)
        scheduler.runCurrent()
        val result = kotlinx.coroutines.withTimeout(5_000) { run.await() }

        assertEquals(1, result.stored, "OL-09: a disabled prefetch chain downloaded its remaining chapter")
        assertEquals(OnlinePrefetchSkip.DISABLED, result.skip)
        assertEquals(1, fixture.backend.audioCalls.get())
        assertEquals(1, server.requestCount, "No c3 HTTP request after disabling")
        assertFalse(fixture.fileCache.isCached(fixture.ref("c3")))
      }
    }
  }
}
