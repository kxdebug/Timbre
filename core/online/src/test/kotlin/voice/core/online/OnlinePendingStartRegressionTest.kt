package voice.core.online

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import voice.core.data.ChapterId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class OnlinePendingStartRegressionTest {
  @Test
  fun oldAndTargetChapterTicksCannotConsumeAnExplicitStartBeforeTheControllerCompletes() = runBlocking {
    OnlineRegressionFixture().use { fixture ->
      fixture.seed()
      val bookId = fixture.bookId()
      fixture.catalog.requestStartAt(REGRESSION_SOURCE, "book", "c2")
      val token = assertNotNull(fixture.catalog.pendingStartToken(bookId))

      fixture.catalog.updatePosition(bookId, ChapterId(OnlineUri.build(REGRESSION_SOURCE, "book", "c1")), 12_001)
      fixture.catalog.updatePosition(bookId, ChapterId(OnlineUri.build(REGRESSION_SOURCE, "book", "c2")), 15_000)
      val selected = assertNotNull(fixture.catalog.content(bookId))
      assertEquals("c2", OnlineUri.parse(selected.currentChapter.value)?.chapterId)
      assertEquals(0L, selected.positionInChapter)
      assertEquals(token, fixture.catalog.pendingStartToken(bookId))

      assertTrue(fixture.catalog.completePendingStart(bookId, token))
      assertFalse(fixture.catalog.hasPendingStart(bookId))
      fixture.catalog.updatePosition(bookId, ChapterId(OnlineUri.build(REGRESSION_SOURCE, "book", "c2")), 200)
      assertEquals(200L, assertNotNull(fixture.catalog.content(bookId)).positionInChapter)
    }
  }

  @Test
  fun choosingTheCurrentChapterAtZeroIgnoresItsPreviousSixtySecondTick() = runBlocking {
    OnlineRegressionFixture().use { fixture ->
      fixture.seed(position = 60_000)
      val bookId = fixture.bookId()
      fixture.catalog.requestStartAt(REGRESSION_SOURCE, "book", "c1")
      val token = assertNotNull(fixture.catalog.pendingStartToken(bookId))
      fixture.catalog.updatePosition(bookId, ChapterId(OnlineUri.build(REGRESSION_SOURCE, "book", "c1")), 60_001)

      assertEquals(0L, assertNotNull(fixture.catalog.content(bookId)).positionInChapter)
      assertTrue(fixture.catalog.completePendingStart(bookId, token))
      fixture.catalog.flushPositions(bookId)
      assertEquals(0L, fixture.books.value.single().positionMs)
    }
  }

  @Test
  fun completionAndCancellationOfAnOldTokenCannotClearANewerChoice() = runBlocking {
    OnlineRegressionFixture().use { fixture ->
      fixture.seed()
      val bookId = fixture.bookId()
      fixture.catalog.requestStartAt(REGRESSION_SOURCE, "book", "c2")
      val oldToken = assertNotNull(fixture.catalog.pendingStartToken(bookId))
      fixture.catalog.requestStartAt(REGRESSION_SOURCE, "book", "c3")
      val newToken = assertNotNull(fixture.catalog.pendingStartToken(bookId))

      assertFalse(fixture.catalog.completePendingStart(bookId, oldToken))
      fixture.catalog.cancelPendingStart(bookId, oldToken)
      assertEquals(newToken, fixture.catalog.pendingStartToken(bookId))
      assertEquals("c3", OnlineUri.parse(assertNotNull(fixture.catalog.content(bookId)).currentChapter.value)?.chapterId)
      assertTrue(fixture.catalog.completePendingStart(bookId, newToken))
    }
  }

  @Test
  fun cancellingTheCurrentChoiceAllowsTheExistingSessionToReportPositionsAgain() = runBlocking {
    OnlineRegressionFixture().use { fixture ->
      fixture.seed(position = 12_000)
      val bookId = fixture.bookId()
      fixture.catalog.requestStartAt(REGRESSION_SOURCE, "book", "c2")
      val token = assertNotNull(fixture.catalog.pendingStartToken(bookId))
      fixture.catalog.cancelPendingStart(bookId, token)

      assertFalse(fixture.catalog.hasPendingStart(bookId))
      fixture.catalog.updatePosition(bookId, ChapterId(OnlineUri.build(REGRESSION_SOURCE, "book", "c1")), 12_500)
      assertEquals(12_500L, assertNotNull(fixture.catalog.content(bookId)).positionInChapter)
    }
  }
}
