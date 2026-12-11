package voice.app

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.runner.RunWith
import voice.core.data.repo.internals.AppDb
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@RunWith(AndroidJUnit4::class)
class DataMigrationRegressionTest {

  @Rule
  @JvmField
  val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), AppDb::class.java)

  @Before
  fun verifyValidationPackage() {
    assertEquals(
      DataMigrationFixtures.VALIDATION_PACKAGE,
      InstrumentationRegistry.getInstrumentation().targetContext.packageName,
      "This suite is restricted to the isolated validation application",
    )
  }

  @Test
  fun data01_populatedVersion51SurvivesActualAndroidRoomUpgradeAndReopen() = runTest(timeout = 30.seconds) {
    val fixture = DataMigrationFixtures()
    helper.createDatabase(fixture.databasePath, 51).use { fixture.seedLegacyState(it) }

    fixture.openCurrent().useDataMigrationDatabase { fixture.assertLegacyState(it) }
    fixture.openCurrent().useDataMigrationDatabase { fixture.assertLegacyState(it) }
  }

  @Test
  fun data01_version56KeepsLegacyStateAlongsideAlreadyMigratedState() = runTest(timeout = 30.seconds) {
    val fixture = DataMigrationFixtures()
    helper.createDatabase(fixture.databasePath, 56).use {
      fixture.seedLegacyState(it)
      fixture.seedModernStateAt56(it)
    }

    fixture.openCurrent().useDataMigrationDatabase { db ->
      fixture.assertLegacyState(db)
      val modern = db.bookContentDao().all().single { it.id.value == DataMigrationFixtures.MODERN_ID }
      assertEquals(777L, modern.positionInChapter)
      assertEquals(1.25F, modern.playbackSpeed)
      assertEquals(DataMigrationFixtures.MODERN_CHAPTER, modern.currentChapter.value)
      assertEquals(2, db.bookContentDao().all().size)
    }
    fixture.openCurrent().useDataMigrationDatabase { fixture.assertLegacyState(it) }
  }

  @Test
  fun data04_version32OpensThroughActualAndroidRoomAndItsProductionMigrationSet() {
    assertHistoricalVersionOpens(32)
  }

  @Test
  fun data04_version34OpensThroughActualAndroidRoomAndItsProductionMigrationSet() {
    assertHistoricalVersionOpens(34)
  }

  private fun assertHistoricalVersionOpens(version: Int) {
    val fixture = DataMigrationFixtures()
    fixture.createPreRoomDatabase(version)

    fixture.openCurrent().useDataMigrationDatabase { db ->
      assertEquals(61, db.openHelper.writableDatabase.version)
      db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM content2").use { cursor ->
        assertTrue(cursor.moveToFirst())
        assertEquals(0, cursor.getInt(0))
      }
    }
    fixture.openCurrent().useDataMigrationDatabase { db ->
      assertEquals(61, db.openHelper.writableDatabase.version)
    }
  }
}
