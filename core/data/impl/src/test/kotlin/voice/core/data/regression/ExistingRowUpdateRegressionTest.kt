package voice.core.data.regression

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import voice.core.data.BookContent
import voice.core.data.ChapterId
import voice.core.data.repo.internals.dao.BookContentDao
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class ExistingRowUpdateRegressionTest {
  @Test
  fun existingContentUpdatePublishesFlowAndMemoryOnlyUpdateDoesNotWriteRoom() = runTest {
    DataRegressionEnvironment().use { env ->
      val original = env.putBook("https://updates.example.test/book")
      val observed = CompletableDeferred<BookContent?>()
      val collector = launch(start = CoroutineStart.UNDISPATCHED) {
        observed.complete(env.contentRepo.flow(original.id).first { it?.name == "Updated" })
      }
      val updated = env.contentRepo.update(original.id) { it.copy(name = "Updated") }
      assertEquals(updated, observed.await())
      collector.join()
      assertEquals(updated, env.db.bookContentDao().all().single())
      val memory = env.contentRepo.update(original.id, persist = false) { it.copy(positionInChapter = 55_000L) }
      assertEquals(memory, env.contentRepo.get(original.id))
      assertEquals(0L, env.db.bookContentDao().all().single().positionInChapter)
    }
  }

  @Test
  fun durationCasPreservesNewerDurationAndOtherChapterFields() = runTest {
    DataRegressionEnvironment().use { env ->
      val original = env.putBook("https://updates.example.test/book")
      val id = original.currentChapter
      val before = assertNotNull(env.chapterRepo.get(id))
      assertTrue(env.chapterRepo.updateDurationIfPresent(id, 60_000L, 80_000L))
      assertFalse(env.chapterRepo.updateDurationIfPresent(id, 60_000L, 137_200L))
      val stored = assertNotNull(env.db.chapterDao().chapter(id))
      assertEquals(before.copy(duration = 80_000L), stored)
      assertEquals(stored, env.chapterRepo.get(id))
    }
  }

  @Test
  fun successfulDurationCasPublishesChangeAndMissingChapterDoesNotAppear() = runTest {
    DataRegressionEnvironment().use { env ->
      val original = env.putBook("https://updates.example.test/book")
      val changed = CompletableDeferred<ChapterId>()
      val collector = launch(start = CoroutineStart.UNDISPATCHED) {
        changed.complete(env.chapterRepo.changes.first())
      }
      assertTrue(env.chapterRepo.updateDurationIfPresent(original.currentChapter, 60_000L, 90_000L))
      assertEquals(original.currentChapter, changed.await())
      collector.join()
      val missing = ChapterId("https://updates.example.test/missing.mp3")
      assertFalse(env.chapterRepo.updateDurationIfPresent(missing, 0L, 100L))
      assertNull(env.db.chapterDao().chapter(missing))
      assertNull(env.chapterRepo.get(missing))
    }
  }

  @Test
  fun cancellationAfterContentSqlCommitStillPublishesTheCommittedCache() = runTest {
    lateinit var gated: CommittedUpdateGate
    DataRegressionEnvironment { dao -> CommittedUpdateGate(dao).also { gated = it } }.use { env ->
      val original = env.putBook("https://updates.example.test/book")
      val update = launch { val _ = env.contentRepo.update(original.id) { it.copy(positionInChapter = 45_000L) } }
      gated.committed.await()
      update.cancel()
      gated.release.complete(Unit)
      update.join()
      assertEquals(45_000L, env.db.bookContentDao().all().single().positionInChapter)
      assertEquals(45_000L, assertNotNull(env.contentRepo.get(original.id)).positionInChapter)
    }
  }

  @Test
  fun cancellationAfterDurationSqlCommitStillRefreshesItsCache() = runTest {
    DataRegressionEnvironment().use { env ->
      val original = env.putBook("https://updates.example.test/book")
      val committed = CompletableDeferred<Unit>()
      val release = CompletableDeferred<Unit>()
      val actual = env.db.chapterDao()
      val gated = object : voice.core.data.repo.internals.dao.ChapterDao by actual {
        override suspend fun updateDurationIfPresent(
          id: ChapterId,
          expectedDuration: Long,
          duration: Long,
        ): Int {
          val count = actual.updateDurationIfPresent(id, expectedDuration, duration)
          committed.complete(Unit)
          release.await()
          return count
        }
      }
      val chapters = voice.core.data.repo.ChapterRepoImpl(gated)
      assertEquals(60_000L, assertNotNull(chapters.get(original.currentChapter)).duration)
      val update = launch { val _ = chapters.updateDurationIfPresent(original.currentChapter, 60_000L, 95_000L) }
      committed.await()
      update.cancel()
      release.complete(Unit)
      update.join()
      assertEquals(95_000L, assertNotNull(actual.chapter(original.currentChapter)).duration)
      assertEquals(95_000L, assertNotNull(chapters.get(original.currentChapter)).duration)
    }
  }

  private class CommittedUpdateGate(private val delegate: BookContentDao) : BookContentDao by delegate {
    val committed = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()
    override suspend fun updateExisting(content: BookContent): Int {
      val count = delegate.updateExisting(content)
      committed.complete(Unit)
      release.await()
      return count
    }
  }
}
