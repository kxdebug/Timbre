package voice.core.data.regression

import android.content.Context
import androidx.room.testing.MigrationTestHelper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.runner.RunWith
import voice.core.data.repo.internals.AppDb
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

@RunWith(AndroidJUnit4::class)
class LegacyStateUpgradeRegressionTest {

  @Rule
  @JvmField
  val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), AppDb::class.java)

  @Test
  fun data01_populatedVersion51StateSurvivesTheRealRoomUpgradeAndReopen() = runTest(timeout = 20.seconds) {
    val fixture = RoomMigrationFixtures(ApplicationProvider.getApplicationContext<Context>())
    helper.createDatabase(fixture.databasePath, 51).use { fixture.seedLegacyState(it) }

    fixture.openCurrent().useDatabase { fixture.assertLegacyState(it) }
    fixture.openCurrent().useDatabase { fixture.assertLegacyState(it) }
  }

  @Test
  fun data01_version56PreservesBothLegacyStateAndAlreadyMigratedBooks() = runTest(timeout = 20.seconds) {
    val fixture = RoomMigrationFixtures(ApplicationProvider.getApplicationContext<Context>())
    helper.createDatabase(fixture.databasePath, 56).use {
      fixture.seedLegacyState(it)
      fixture.seedModernStateAt56(it)
    }

    fixture.openCurrent().useDatabase { db ->
      fixture.assertLegacyState(db)
      val modern = db.bookContentDao().all().single { it.id.value == RoomMigrationFixtures.MODERN_ID }
      assertEquals(777L, modern.positionInChapter)
      assertEquals(1.25F, modern.playbackSpeed)
      assertEquals(RoomMigrationFixtures.MODERN_CHAPTER, modern.currentChapter.value)
      assertEquals(2, db.bookContentDao().all().size)
    }
    fixture.openCurrent().useDatabase { fixture.assertLegacyState(it) }
  }
}
