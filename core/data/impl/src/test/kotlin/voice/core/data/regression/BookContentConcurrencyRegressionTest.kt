package voice.core.data.regression

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import voice.core.data.BookContent
import voice.core.data.repo.BookContentRepoImpl
import voice.core.data.repo.BookRepositoryImpl
import voice.core.data.repo.ChapterRepoImpl
import voice.core.data.repo.internals.dao.BookContentDao
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.time.Duration.Companion.seconds

@RunWith(AndroidJUnit4::class)
class BookContentConcurrencyRegressionTest {

  @Test
  fun data02_activityReconciliationCannotOverwriteAConcurrentPersistedPosition() = runTest(timeout = 10.seconds) {
    lateinit var gate: BatchWriteGate
    DataRegressionEnvironment { delegate ->
      BatchWriteGate(delegate).also { gate = it }
    }.use { env ->
      val content = env.putBook(
        id = "file:///local/concurrent-book",
        durationMs = 120_000L,
        positionMs = 10_000L,
      )
      val reconcile = launch { env.contentRepo.setAllInactiveExcept(emptyList()) }
      gate.entered.await()
      val save = launch {
        env.bookRepo.updatePlaybackPosition(content.id, content.currentChapter, 90_000L, persist = true)
      }
      try {
        runCurrent()
      } finally {
        val _ = gate.release.complete(Unit)
      }
      joinAll(reconcile, save)

      val persisted = env.db.bookContentDao().all().single()
      val cached = assertNotNull(env.contentRepo.get(content.id))
      assertEquals(90_000L, persisted.positionInChapter, "Room=$persisted; cache=$cached")
      assertEquals(90_000L, cached.positionInChapter)
      assertFalse(persisted.isActive)
      assertFalse(cached.isActive)
      assertEquals(content.currentChapter, persisted.currentChapter)
      val reopenedContent = BookContentRepoImpl(env.db.bookContentDao())
      val reopened = BookRepositoryImpl(ChapterRepoImpl(env.db.chapterDao()), reopenedContent)
      assertEquals(90_000L, assertNotNull(reopened.get(content.id)).content.positionInChapter)
    }
  }

  private class BatchWriteGate(private val delegate: BookContentDao) : BookContentDao by delegate {
    val entered = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()

    override suspend fun insertAll(contents: List<BookContent>) {
      val _ = entered.complete(Unit)
      release.await()
      delegate.insertAll(contents)
    }
  }
}
