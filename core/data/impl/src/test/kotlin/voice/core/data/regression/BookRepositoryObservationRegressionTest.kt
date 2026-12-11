package voice.core.data.regression

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.cash.turbine.test
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.time.Duration.Companion.seconds

@RunWith(AndroidJUnit4::class)
class BookRepositoryObservationRegressionTest {

  @Test
  fun data06_aContinuousLibraryCollectorObservesChapterOnlyChanges() = runTest(timeout = 10.seconds) {
    DataRegressionEnvironment().use { env ->
      val content = env.putBook("https://nas.test/duration-book", durationMs = 42_000L)
      env.bookRepo.flow().test(timeout = 2.seconds) {
        assertEquals(42_000L, awaitItem().single().duration)
        val chapter = assertNotNull(env.chapterRepo.get(content.currentChapter))
        env.chapterRepo.put(chapter.copy(duration = 50_000L))

        assertEquals(50_000L, awaitItem().single().duration)
        assertEquals(50_000L, assertNotNull(env.db.chapterDao().chapter(chapter.id)).duration)
        assertEquals(content, env.contentRepo.get(content.id))
        cancelAndIgnoreRemainingEvents()
      }
    }
  }

  @Test
  fun data06_livePositionsStillDoNotReemitTheWholeLibrary() = runTest(timeout = 10.seconds) {
    DataRegressionEnvironment().use { env ->
      val content = env.putBook("https://nas.test/live-position-book", durationMs = 120_000L)
      env.bookRepo.flow().test {
        awaitItem()
        env.bookRepo.updatePlaybackPosition(content.id, content.currentChapter, 40_000L, persist = false)
        assertEquals(40_000L, env.bookRepo.positionFlow(content.id).first()!!.positionInChapter)
        expectNoEvents()
        cancelAndIgnoreRemainingEvents()
      }
    }
  }
}
