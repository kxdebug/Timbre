package voice.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import voice.core.data.ChapterId
import voice.core.online.OnlineUri
import voice.core.ui.VoiceTheme
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Real detail buttons enter the production VM, controller, VoicePlayer and an independent MediaSession. */
@RunWith(AndroidJUnit4::class)
class BookshelfSearchPlaybackRegressionDeviceTest {
  @get:Rule
  val compose = createComposeRule()

  private lateinit var search: BookshelfSearchDeviceFixtures
  private lateinit var playback: BookshelfSearchPlaybackDeviceFixture
  private var visible by mutableStateOf(true)
  private var contentShown = false

  @Before
  fun prepare() {
    search = BookshelfSearchDeviceFixtures("BSH07-real-playback")
    playback = BookshelfSearchPlaybackDeviceFixture(search)
    runBlocking { playback.prepare() }
  }

  @After
  fun cleanup() {
    try {
      if (contentShown) {
        compose.runOnIdle { visible = false }
        compose.waitForIdle()
      }
    } finally {
      try {
        if (::playback.isInitialized) playback.close()
      } finally {
        if (::search.isInitialized) search.close()
      }
    }
  }

  @Test
  fun realDetailsChapterTwoSelectionReplacesTheSameBooksReadyChapterOneQueue() {
    val before = runBlocking { playback.snapshot() }
    assertEquals("c1", before.rawChapter)
    assertEquals(12_000L, before.rawPosition)
    showDetails()
    compose.onNodeWithText("BSH second chapter").performClick()
    runBlocking { playback.assertSelectedAndPlay("c2") }
  }

  @Test
  fun sameChapterRestartSurvivesAnOldTickUntilTheRealControllerHandoffCompletes() {
    val before = runBlocking { playback.snapshot() }
    val started = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()
    playback.current.beforeUpdate = {
      val _ = started.complete(Unit)
      release.await()
    }
    try {
      showDetails()
      compose.onNodeWithText("BSH first chapter").performClick()
      runBlocking { withTimeout(5_000) { started.await() } }
      val token = assertNotNull(search.catalog.pendingStartToken(search.bookId))
      search.catalog.updatePosition(search.bookId, chapterId("c1"), before.rawPosition)
      assertEquals(token, search.catalog.pendingStartToken(search.bookId))
      val selected = runBlocking { assertNotNull(search.catalog.content(search.bookId)) }
      assertEquals(chapterId("c1"), selected.currentChapter)
      assertEquals(0L, selected.positionInChapter)
      assertTrue(playback.navigation.isEmpty())
      search.note(
        "BSH07 same-chapter choice pending=$token; controlled delayed tick came from actual old READY snapshot=$before; not a production PositionUpdater assertion",
      )
      val _ = release.complete(Unit)
      runBlocking { playback.assertSelectedAndPlay("c1") }
    } finally {
      val _ = release.complete(Unit)
    }
  }

  @Test
  fun failedRealControllerHandoffWithdrawsOnlyItsPendingChoiceAndAllowsRetry() {
    val attempted = CompletableDeferred<Unit>()
    playback.current.beforeUpdate = {
      val _ = attempted.complete(Unit)
      error("BSH07 synthetic isolated current-book commit failure")
    }
    showDetails()
    compose.onNodeWithText("BSH second chapter").performClick()
    runBlocking {
      withTimeout(5_000) { attempted.await() }
      playback.awaitSelectionJob()
      playback.awaitSnapshot { it.rawCount == 0 && it.observedCount == 0 }
      assertEquals(search.bookId, playback.current.data.first())
      assertNull(search.catalog.pendingStartToken(search.bookId))
      assertTrue(playback.navigation.isEmpty())
      search.catalog.updatePosition(search.bookId, chapterId("c1"), 12_500)
      val recovered = assertNotNull(search.catalog.content(search.bookId))
      assertEquals(chapterId("c1"), recovered.currentChapter)
      assertEquals(12_500L, recovered.positionInChapter)
      playback.assertControlSurvives()
    }
    playback.current.beforeUpdate = {}
    compose.onNodeWithText("BSH second chapter").performClick()
    runBlocking { playback.assertSelectedAndPlay("c2") }
  }

  @Test
  fun olderCanceledControllerAttemptCannotClearTheNewerClickToken() {
    val firstStarted = CompletableDeferred<Unit>()
    val firstCanceling = CompletableDeferred<Unit>()
    val releaseFirstFinally = CompletableDeferred<Unit>()
    val secondStarted = CompletableDeferred<Unit>()
    val releaseSecond = CompletableDeferred<Unit>()
    val attempts = AtomicInteger()
    playback.current.beforeUpdate = {
      when (attempts.incrementAndGet()) {
        1 -> {
          val _ = firstStarted.complete(Unit)
          try {
            awaitCancellation()
          } finally {
            withContext(NonCancellable) {
              val _ = firstCanceling.complete(Unit)
              releaseFirstFinally.await()
            }
          }
        }
        2 -> {
          val _ = secondStarted.complete(Unit)
          releaseSecond.await()
        }
        else -> error("Unexpected third controller handoff")
      }
    }
    try {
      showDetails()
      compose.onNodeWithText("BSH second chapter").performClick()
      runBlocking { withTimeout(5_000) { firstStarted.await() } }
      val firstToken = assertNotNull(search.catalog.pendingStartToken(search.bookId))
      val olderJob = runBlocking { playback.selectionJob() }
      compose.onNodeWithText("BSH first chapter").performClick()
      runBlocking {
        withTimeout(5_000) {
          firstCanceling.await()
          secondStarted.await()
        }
      }
      val secondToken = assertNotNull(search.catalog.pendingStartToken(search.bookId))
      assertNotEquals(firstToken, secondToken)
      val _ = releaseFirstFinally.complete(Unit)
      runBlocking { withTimeout(5_000) { olderJob.join() } }
      assertEquals(secondToken, search.catalog.pendingStartToken(search.bookId), "Older attempt's finally must not cancel the newer choice")
      val selected = runBlocking { assertNotNull(search.catalog.content(search.bookId)) }
      assertEquals(chapterId("c1"), selected.currentChapter)
      assertEquals(0L, selected.positionInChapter)
      assertTrue(playback.navigation.isEmpty())
      val _ = releaseSecond.complete(Unit)
      runBlocking { playback.assertSelectedAndPlay("c1") }
      assertEquals(2, attempts.get())
    } finally {
      val _ = releaseFirstFinally.complete(Unit)
      val _ = releaseSecond.complete(Unit)
    }
  }

  private fun showDetails() {
    compose.setContent { VoiceTheme { if (visible) search.Details(playback::onBookClick) } }
    contentShown = true
    compose.waitUntil(5_000) { compose.onAllNodesWithText("BSH second chapter").fetchSemanticsNodes().isNotEmpty() }
  }

  private fun chapterId(chapter: String): ChapterId = ChapterId(OnlineUri.build(BOOKSHELF_SEARCH_SOURCE, "book", chapter))
}
