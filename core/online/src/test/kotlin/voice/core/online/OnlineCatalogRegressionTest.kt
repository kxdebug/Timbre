package voice.core.online

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.runner.RunWith
import voice.core.data.ChapterId
import voice.core.data.backup.BackupBookSelection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

@RunWith(AndroidJUnit4::class)
class OnlineCatalogRegressionTest {
  @Test
  fun ol04RefreshRetainsAPositionCommittedWhileTheSourceWasLoading() = runBlocking {
    OnlineRegressionFixture().use { fixture ->
      fixture.seed(current = "c2", position = 42_000)
      val started = CompletableDeferred<Unit>()
      val release = CompletableDeferred<Unit>()
      fixture.backend.chapterHandler = {
        started.complete(Unit)
        release.await()
        regressionChapters() + OnlineChapter("c4", "New chapter", 60, 4)
      }
      val refresh = async { fixture.catalog.refreshChapters(fixture.bookId()) }
      started.await()
      fixture.catalog.updatePosition(fixture.bookId(), ChapterId(OnlineUri.build(REGRESSION_SOURCE, "book", "c3")), 9_000)
      awaitOnlinePositionCommit(fixture.catalog, "$REGRESSION_SOURCE::book", "c3", 9_000)
      release.complete(Unit)
      val _ = refresh.await()

      val stored = fixture.books.value.single()
      assertEquals("c3", stored.currentChapterId, "OL-04: refresh rolled the latest committed chapter back")
      assertEquals(9_000L, stored.positionMs)
    }
  }

  @Test
  fun ol04RemovingTheOldChapterDoesNotClearANewerSurvivingPosition() = runBlocking {
    OnlineRegressionFixture().use { fixture ->
      fixture.seed(current = "c2", position = 42_000)
      val started = CompletableDeferred<Unit>()
      val release = CompletableDeferred<Unit>()
      fixture.backend.chapterHandler = {
        started.complete(Unit)
        release.await()
        regressionChapters().filterNot { it.id == "c2" }
      }
      val refresh = async { fixture.catalog.refreshChapters(fixture.bookId()) }
      started.await()
      fixture.catalog.updatePosition(fixture.bookId(), ChapterId(OnlineUri.build(REGRESSION_SOURCE, "book", "c3")), 9_000)
      awaitOnlinePositionCommit(fixture.catalog, "$REGRESSION_SOURCE::book", "c3", 9_000)
      release.complete(Unit)
      val _ = refresh.await()

      val content = assertNotNull(fixture.catalog.content(fixture.bookId()))
      assertEquals("c3", OnlineUri.parse(content.currentChapter.value)?.chapterId)
      assertEquals(9_000L, content.positionInChapter, "OL-04: the valid live position was reset using the old chapter")
      assertEquals("c3", fixture.books.value.single().currentChapterId)
    }
  }

  @Test
  fun ol05RestoredPositionWinsOverThisCatalogsPreviousSession() = runBlocking {
    OnlineRegressionFixture().use { fixture ->
      fixture.seed()
      fixture.catalog.updatePosition(fixture.bookId(), ChapterId(OnlineUri.build(REGRESSION_SOURCE, "book", "c3")), 90_000)
      awaitOnlinePositionCommit(fixture.catalog, "$REGRESSION_SOURCE::book", "c3", 90_000)
      val payload = Json.parseToJsonElement(
        """[{"source":"$REGRESSION_SOURCE","bookId":"book","title":"Restored","currentChapterId":"c1","positionInChapter":10000}]""",
      )

      val restored = fixture.contributor.restore(payload, BackupBookSelection.All)

      assertEquals(1, restored.restored)
      assertEquals("c1", fixture.books.value.single().currentChapterId, "Arrangement: the actual restore must have reached the shelf store")
      assertEquals(10_000L, fixture.books.value.single().positionMs)
      val content = assertNotNull(fixture.catalog.content(fixture.bookId()))
      assertEquals(
        "c1",
        OnlineUri.parse(content.currentChapter.value)?.chapterId,
        "OL-05: the old session chapter masked a successful restore",
      )
      assertEquals(10_000L, content.positionInChapter)
    }
  }

  @Test
  fun ol12BackupIncludesTheLatestPositionInsideThePersistenceThrottleWindow() = runBlocking {
    OnlineRegressionFixture().use { fixture ->
      fixture.seed()
      val chapterId = ChapterId(OnlineUri.build(REGRESSION_SOURCE, "book", "c1"))
      fixture.catalog.updatePosition(fixture.bookId(), chapterId, 10_000)
      awaitOnlinePositionCommit(fixture.catalog, "$REGRESSION_SOURCE::book", "c1", 10_000)
      fixture.catalog.updatePosition(fixture.bookId(), chapterId, 12_000)
      assertEquals(12_000L, fixture.catalog.livePosition("$REGRESSION_SOURCE::book")?.positionMs)

      val payload = fixture.contributor.save(BackupBookSelection.All).payload

      val position = payload.jsonArray.single().jsonObject.getValue("positionInChapter").jsonPrimitive.content.toLong()
      assertEquals(12_000L, position, "OL-12: a backup snapshot omitted the latest in-memory position")
    }
  }
}
