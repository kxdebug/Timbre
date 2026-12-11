package voice.app

import android.database.sqlite.SQLiteConstraintException
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Before
import org.junit.Rule
import org.junit.runner.RunWith
import voice.core.data.BookId
import voice.core.data.ChapterId
import voice.core.data.repo.ChapterRepoImpl
import voice.core.data.repo.internals.AppDb
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class DataLegacyStateRegressionDeviceTest {
  @Rule
  @JvmField
  val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), AppDb::class.java)

  @Before
  fun verifyValidationPackage() {
    assertEquals(
      DataMigrationFixtures.VALIDATION_PACKAGE,
      InstrumentationRegistry.getInstrumentation().targetContext.packageName,
    )
  }

  @Test
  fun data01_realWaveStateSurvivesUpgradeAndReopenAndPlaysFromItsSavedPosition() = runBlocking(Dispatchers.IO) {
    val fixture = upgradedFixture()
    fixture.openCurrent().useDataMigrationDatabase { db ->
      val _ = fixture.assertState(db, fixture.sourceId, fixture.sourceChapters)
    }
    val reopened = fixture.openCurrent().useDataMigrationDatabase { db ->
      fixture.assertState(db, fixture.sourceId, fixture.sourceChapters)
    }
    assertEquals("file", Uri.parse(reopened.currentChapter.value).scheme)
    recordStage("real WAV state survived upgrade and reopen with chapter=2 position=42000")
    playRestoredWave(Uri.parse(reopened.currentChapter.value), reopened.positionInChapter)
  }

  @Test
  fun data01_completeSafIdentityClaimsContentChaptersAndBookmarksAndSurvivesReopen() = runBlocking(Dispatchers.IO) {
    val fixture = upgradedFixture()
    fixture.openCurrent().useDataMigrationDatabase { db ->
      val chapters = ChapterRepoImpl(db.chapterDao())
      assertNull(chapters.get(fixture.targetChapters[1]))
      val repo = fixture.repository(db, chapters)
      val claimed = assertNotNull(repo.claimLegacyState(fixture.targetId, fixture.targetChapters))
      assertEquals(fixture.targetId, claimed.id)
      assertEquals(fixture.assertState(db, fixture.targetId, fixture.targetChapters), claimed)
      assertNull(repo.get(fixture.sourceId))
      assertEquals(claimed, repo.get(fixture.targetId))
      assertEquals(120_000L, assertNotNull(chapters.get(fixture.targetChapters[1])).duration)
      assertEquals(1, db.bookContentDao().all().size)
      recordStage("exact Android primary-volume identity claimed all content, chapters and bookmarks")
    }
    fixture.openCurrent().useDataMigrationDatabase { db ->
      val _ = fixture.assertState(db, fixture.targetId, fixture.targetChapters)
      assertFalse(db.bookContentDao().all().any { it.id == fixture.sourceId })
    }
  }

  @Test
  fun data01_partialWrongOrUnknownProviderIdentitiesKeepTheFileState() = runBlocking(Dispatchers.IO) {
    val fixture = upgradedFixture()
    fixture.openCurrent().useDataMigrationDatabase { db ->
      val repo = fixture.repository(db)
      val contents = repo.all()
      val bookmarks = db.bookmarkDao().all()
      assertNull(repo.claimLegacyState(fixture.targetId, fixture.targetChapters.take(1)))
      val wrongChapter = ChapterId(fixture.documentUri(File(fixture.root, "wrong.wav")).toString())
      assertNull(repo.claimLegacyState(fixture.targetId, listOf(fixture.targetChapters[0], wrongChapter)))
      assertNull(
        repo.claimLegacyState(
          BookId(fixture.targetId.value.replace("com.android.externalstorage.documents", "voice.validation.unknown")),
          fixture.targetChapters,
        ),
      )
      assertEquals(contents, repo.all())
      assertEquals(contents, db.bookContentDao().all())
      assertEquals(bookmarks, db.bookmarkDao().all())
      val _ = fixture.assertState(db, fixture.sourceId, fixture.sourceChapters)
    }
  }

  @Test
  fun data01_existingSafTargetIsReturnedUnchangedAndTheLegacyRecordIsKept() = runBlocking(Dispatchers.IO) {
    val fixture = upgradedFixture()
    fixture.openCurrent().useDataMigrationDatabase { db ->
      val source = fixture.assertState(db, fixture.sourceId, fixture.sourceChapters)
      val existing = source.copy(
        id = fixture.targetId,
        chapters = fixture.targetChapters,
        currentChapter = fixture.targetChapters[0],
        positionInChapter = 777L,
        playbackSpeed = 1.25F,
        name = "Existing target must win",
      )
      source.chapters.zip(fixture.targetChapters).forEach { (oldId, newId) ->
        db.chapterDao().insert(assertNotNull(db.chapterDao().chapter(oldId)).copy(id = newId))
      }
      db.bookContentDao().insert(existing)
      val repo = fixture.repository(db)
      assertEquals(existing, repo.claimLegacyState(fixture.targetId, fixture.targetChapters))
      assertEquals(existing, repo.get(fixture.targetId))
      assertEquals(source, repo.get(fixture.sourceId))
      assertEquals(2, db.bookContentDao().all().size)
      assertEquals(fixture.sourceId, db.bookmarkDao().all().single().bookId)
    }
  }

  @Test
  fun data01_failedClaimRollsBackDatabaseAndDoesNotPublishCaches() = runBlocking(Dispatchers.IO) {
    val fixture = upgradedFixture()
    fixture.openCurrent().useDataMigrationDatabase { db ->
      val chapters = ChapterRepoImpl(db.chapterDao())
      val repo = fixture.repository(db, chapters)
      val contentsBefore = repo.all()
      val bookmarksBefore = db.bookmarkDao().all()
      val allIds = fixture.sourceChapters + fixture.targetChapters
      val chaptersBefore = db.chapterDao().chapters(allIds)
      assertNull(chapters.get(fixture.targetChapters[0]))
      val target = fixture.targetId.value.replace("'", "''")
      db.openHelper.writableDatabase.execSQL(
        "CREATE TRIGGER data_legacy_claim_abort BEFORE INSERT ON content2 " +
          "WHEN NEW.id = '$target' BEGIN SELECT RAISE(ABORT, 'validation claim write failure'); END",
      )
      assertFailsWith<SQLiteConstraintException> { repo.claimLegacyState(fixture.targetId, fixture.targetChapters) }
      assertEquals(contentsBefore, db.bookContentDao().all())
      assertEquals(contentsBefore, repo.all())
      assertEquals(chaptersBefore, db.chapterDao().chapters(allIds))
      assertEquals(bookmarksBefore, db.bookmarkDao().all())
      assertNull(repo.get(fixture.targetId))
      assertNull(chapters.get(fixture.targetChapters[0]))
      assertNull(repo.positionFlow(fixture.targetId).first())
      recordStage("real SQLite claim failure rolled back all rows and left repository caches unpublished")
    }
  }

  @Test
  fun data01_ambiguousLegacyRootIsNotClaimed() = runBlocking(Dispatchers.IO) {
    val fixture = upgradedFixture()
    fixture.openCurrent().useDataMigrationDatabase { db ->
      val source = fixture.assertState(db, fixture.sourceId, fixture.sourceChapters)
      db.bookContentDao().insert(source.copy(id = BookId("${fixture.sourceId.value}/."), name = "Ambiguous root"))
      val repo = fixture.repository(db)
      val before = repo.all()
      assertNull(repo.claimLegacyState(fixture.targetId, fixture.targetChapters))
      assertEquals(before, repo.all())
      assertEquals(before, db.bookContentDao().all())
      assertEquals(fixture.sourceId, db.bookmarkDao().all().single().bookId)
    }
  }

  private fun upgradedFixture(): DataLegacyStateDeviceFixtures {
    return DataLegacyStateDeviceFixtures().also { fixture ->
      helper.createDatabase(fixture.databasePath, 56).use { fixture.seed(it) }
    }
  }

  private suspend fun playRestoredWave(
    uri: Uri,
    positionMs: Long,
  ) {
    val player = MediaPlayer()
    try {
      val seekCompleted = CompletableDeferred<Unit>()
      player.setOnSeekCompleteListener { val _ = seekCompleted.complete(Unit) }
      player.setDataSource(InstrumentationRegistry.getInstrumentation().targetContext, uri)
      player.prepare()
      assertTrue(player.duration in 119_500..120_500)
      player.seekTo(positionMs, MediaPlayer.SEEK_CLOSEST)
      withTimeout(5_000L) { seekCompleted.await() }
      assertTrue(player.currentPosition.toLong() in (positionMs - 500)..(positionMs + 500))
      player.start()
      withTimeout(5_000L) {
        while (player.currentPosition <= positionMs + 100L) delay(25L)
      }
      assertTrue(player.isPlaying)
      recordStage(
        "native Android player prepared duration=${player.duration} and advanced from saved position=$positionMs to=${player.currentPosition}",
      )
    } finally {
      player.release()
    }
  }

  private fun recordStage(message: String) {
    InstrumentationRegistry.getInstrumentation().sendStatus(
      2,
      Bundle().apply { putString("stream", "\nDATA-01 media stage: $message\n") },
    )
  }
}
