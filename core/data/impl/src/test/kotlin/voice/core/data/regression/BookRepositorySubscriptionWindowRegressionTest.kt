package voice.core.data.regression

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Test
import org.junit.runner.RunWith
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.repo.BookRepositoryImpl
import voice.core.data.repo.ChapterRepo
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@RunWith(AndroidJUnit4::class)
class BookRepositorySubscriptionWindowRegressionTest {
  @Test
  fun libraryFlowCannotLoseTheLastChapterUpdateDuringItsInitialAssembly(): Unit = runTest(timeout = 10.seconds) {
    updateDuringAssembly(perBook = false)
  }

  @Test
  fun singleBookFlowCannotLoseTheLastChapterUpdateDuringItsInitialAssembly(): Unit = runTest(timeout = 10.seconds) {
    updateDuringAssembly(perBook = true)
  }

  @Test
  fun control_initialAssemblyReadsTheLatestPersistedChapter(): Unit = runTest(timeout = 10.seconds) {
    DataRegressionEnvironment().use { env ->
      val content = env.putBook("https://flow.test/initial", durationMs = 1_000)
      val chapter = assertNotNull(env.chapterRepo.get(content.currentChapter))
      env.chapterRepo.put(chapter.copy(duration = 2_000))
      assertEquals(2_000L, env.bookRepo.flow().first().single().chapters.single().duration)
      assertEquals(2_000L, assertNotNull(env.bookRepo.flow(content.id).first()).chapters.single().duration)
      assertEquals(content, env.contentRepo.get(content.id))
    }
  }

  @Test
  fun control_aSubscribedCollectorSeesAChapterOnlyUpdate(): Unit = runTest(timeout = 10.seconds) {
    DataRegressionEnvironment().use { env ->
      val content = env.putBook("https://flow.test/subscribed", durationMs = 1_000)
      val chapter = assertNotNull(env.chapterRepo.get(content.currentChapter))
      val observed = mutableListOf<Long>()
      val collector = backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
        env.bookRepo.flow().collect { observed += it.single().chapters.single().duration }
      }
      try {
        runCurrent()
        assertEquals(listOf(1_000L), observed)
        env.chapterRepo.put(chapter.copy(duration = 2_000))
        runCurrent()
        assertEquals(listOf(1_000L, 2_000L), observed)
        assertEquals(content, env.contentRepo.get(content.id))
      } finally {
        withContext(NonCancellable) { collector.cancelAndJoin() }
      }
    }
  }

  @Test
  fun libraryFlowCannotLoseAnUpdateWhileRebuildingForChangedContent(): Unit = runTest(timeout = 10.seconds) {
    updateDuringAssembly(perBook = false, afterContentChange = true)
  }

  @Test
  fun singleBookFlowCannotLoseAnUpdateWhileRebuildingForChangedContent(): Unit = runTest(timeout = 10.seconds) {
    updateDuringAssembly(perBook = true, afterContentChange = true)
  }

  @Test
  fun control_cancellingTheLibraryCollectorReleasesItsChapterSubscription(): Unit = runTest(timeout = 10.seconds) {
    subscriptionLifecycle(perBook = false)
  }

  @Test
  fun control_cancellingTheSingleBookCollectorReleasesItsChapterSubscription(): Unit = runTest(timeout = 10.seconds) {
    subscriptionLifecycle(perBook = true)
  }

  private suspend fun TestScope.subscriptionLifecycle(perBook: Boolean) {
    DataRegressionEnvironment().use { env ->
      val root = "https://flow.test/lifecycle-$perBook"
      val content = env.putBook(root, chapterUris = listOf("$root/1.mp3", "$root/2.mp3"), durationMs = 1_000)
      val tracker = InitialAssemblyGate(env.chapterRepo, content.chapters[0], content.chapters[1], initiallyBlocked = false)
      val repository = BookRepositoryImpl(tracker, env.contentRepo)
      val flow = if (perBook) repository.flow(content.id) else repository.flow()
      val _ = flow.first()
      assertEquals(0, tracker.activeSubscriptions, "first() must release its upstream child subscription")
      val collector = backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { flow.collect { } }
      try {
        runCurrent()
        assertEquals(1, tracker.activeSubscriptions)
        env.contentRepo.put(content.copy(name = "Changed content"))
        runCurrent()
        assertEquals(1, tracker.activeSubscriptions, "A content replacement must release the previous subscription")
        assertEquals(3, tracker.subscriptions, "first, continuous initial and continuous rebuilt collections must each subscribe once")
      } finally {
        withContext(NonCancellable) { collector.cancelAndJoin() }
      }
      assertEquals(0, tracker.activeSubscriptions, "Cancelling the collector must release every chapter subscriber")
    }
  }

  private suspend fun TestScope.updateDuringAssembly(
    perBook: Boolean,
    afterContentChange: Boolean = false,
  ) {
    DataRegressionEnvironment().use { env ->
      val root = "https://flow.test/${if (perBook) "single" else "library"}"
      val content = env.putBook(root, chapterUris = listOf("$root/1.mp3", "$root/2.mp3"), durationMs = 1_000)
      val first = assertNotNull(env.chapterRepo.get(content.chapters[0]))
      val gate = InitialAssemblyGate(env.chapterRepo, content.chapters[0], content.chapters[1], initiallyBlocked = !afterContentChange)
      val repository = BookRepositoryImpl(gate, env.contentRepo)
      val observed = mutableListOf<Long>()
      val collector = backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
        if (perBook) {
          repository.flow(content.id).collect { book -> observed += assertNotNull(book).chapters.first().duration }
        } else {
          repository.flow().collect { books -> observed += books.single().chapters.first().duration }
        }
      }
      try {
        runCurrent()
        val expectedContent = if (afterContentChange) {
          assertEquals(listOf(1_000L), observed)
          gate.arm()
          content.copy(name = "Rebuilt content").also { env.contentRepo.put(it) }
        } else {
          content
        }
        runCurrent()
        assertTrue(gate.secondReadEntered.isCompleted, "The initial assembly must be suspended after reading chapter one")
        assertEquals(1_000L, assertNotNull(gate.capturedFirst).duration)
        assertEquals(if (afterContentChange) listOf(1_000L) else emptyList(), observed)
        val subscriptionsAtWrite = gate.subscriptions
        env.chapterRepo.put(first.copy(duration = 2_000))
        assertEquals(2_000L, assertNotNull(env.db.chapterDao().chapter(first.id)).duration)
        assertEquals(expectedContent, env.contentRepo.get(content.id), "No content event may rescue the chapter-only update")
        val _ = gate.releaseSecondRead.complete(Unit)
        runCurrent()
        assertTrue(gate.subscriptions > 0, "The same collector must have subscribed to the real SharedFlow")
        val latestGetter = assertNotNull(repository.get(content.id)).chapters.first().duration
        assertEquals(2_000L, latestGetter, "The latest chapter must be available through the actual repository")
        println(
          "subscription-window perBook=$perBook; capturedFirst=${gate.capturedFirst?.duration}; subscriptionsAtWrite=$subscriptionsAtWrite; subscriptionsAfter=${gate.subscriptions}; observed=$observed; latestGetter=$latestGetter; contentUnchanged=true",
        )
        assertEquals(2_000L, observed.lastOrNull(), "A completed chapter-only update cannot be lost before initial changes subscription")
      } finally {
        val _ = gate.releaseSecondRead.complete(Unit)
        withContext(NonCancellable) { collector.cancelAndJoin() }
      }
    }
  }

  private class InitialAssemblyGate(
    private val actual: ChapterRepo,
    private val first: ChapterId,
    private val second: ChapterId,
    initiallyBlocked: Boolean = true,
  ) : ChapterRepo by actual {
    val secondReadEntered = CompletableDeferred<Unit>()
    val releaseSecondRead = CompletableDeferred<Unit>()
    var capturedFirst: Chapter? = null
      private set
    var subscriptions = 0
      private set
    var activeSubscriptions = 0
      private set
    private var gateUsed = false
    private var gateEnabled = initiallyBlocked
    override val changes: Flow<ChapterId> = (actual.changes as SharedFlow<ChapterId>)
      .onSubscription {
        subscriptions++
        activeSubscriptions++
      }
      .onCompletion { activeSubscriptions-- }

    fun arm() {
      check(!gateEnabled && !gateUsed)
      capturedFirst = null
      gateEnabled = true
    }

    override suspend fun get(id: ChapterId): Chapter? {
      if (gateEnabled && id == first && capturedFirst == null) capturedFirst = actual.get(id)
      if (gateEnabled && id == second && !gateUsed) {
        gateUsed = true
        val _ = secondReadEntered.complete(Unit)
        releaseSecondRead.await()
      }
      return actual.get(id)
    }
  }
}
