package voice.app

import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Before
import org.junit.runner.RunWith
import voice.core.data.Book
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

@RunWith(AndroidJUnit4::class)
class DataRepositoryObservationDeviceTest {
  @Before
  fun verifyValidationPackage() {
    assertEquals(
      DataMigrationFixtures.VALIDATION_PACKAGE,
      InstrumentationRegistry.getInstrumentation().targetContext.packageName,
    )
  }

  @Test
  fun data06_chapterOnlyChangeReachesAnEstablishedCollectorOnTheRealClock() = runBlocking(Dispatchers.IO) {
    DataRepositoryDeviceFixtures().use { env ->
      val content = env.putBook("https://data-observation.test/duration", durationMs = 42_000L)
      val emissions = Channel<List<Book>>(Channel.UNLIMITED)
      val observer = launch { env.books.flow().collect { emissions.send(it) } }
      try {
        val initial = withTimeout(5_000L) { emissions.receive() }.single()
        assertEquals(content.id, initial.id)
        assertEquals(42_000L, initial.duration)
        recordStage("initial collector received duration=42000")

        val chapter = assertNotNull(env.chapters.get(content.currentChapter))
        env.chapters.put(chapter.copy(duration = 50_000L))
        assertEquals(50_000L, assertNotNull(env.db.chapterDao().chapter(chapter.id)).duration)
        assertEquals(content, env.contents.get(content.id))
        recordStage("chapter DAO committed duration=50000; content unchanged")

        val chapterOnly = withTimeoutOrNull(5_000L) { emissions.receive() }?.single()
        if (chapterOnly == null) {
          recordStage("no chapter-only emission within 5000ms real; starting content-update health control")
          env.books.updateBook(content.id) { it.copy(name = "DATA-06 collector health control") }
          val healthControl = withTimeout(5_000L) { emissions.receive() }.single()
          assertEquals(content.id, healthControl.id)
          assertEquals("DATA-06 collector health control", healthControl.content.name)
          assertEquals(50_000L, healthControl.duration)
          recordStage("same collector received duration=50000 after actual content update; health control passed")
        } else {
          recordStage("same collector received chapter-only duration=${chapterOnly.duration}")
        }

        assertEquals(
          50_000L,
          assertNotNull(
            chapterOnly,
            "DATA-06: an established healthy collector did not emit the committed chapter-only update before a content update",
          ).duration,
        )
      } finally {
        observer.cancelAndJoin()
        val _ = emissions.close()
      }
    }
  }

  private fun recordStage(message: String) {
    InstrumentationRegistry.getInstrumentation().sendStatus(
      2,
      Bundle().apply { putString("stream", "\nDATA-06 real-clock stage: $message\n") },
    )
  }
}
