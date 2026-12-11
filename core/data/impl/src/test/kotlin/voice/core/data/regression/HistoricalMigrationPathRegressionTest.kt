package voice.core.data.regression

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.runner.RunWith
import voice.core.data.repo.internals.AppDb
import voice.core.data.repo.internals.allMigrations
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class HistoricalMigrationPathRegressionTest {

  @Test
  fun data04_version32MigrationIsActuallyContributedToTheProductionSet() {
    assertTrue(allMigrations().any { it.startVersion == 32 && it.endVersion == 34 })
  }

  @Test
  fun data04_version32OpensThroughTheRealProductionRoomMigrationChain() {
    assertHistoricalVersionOpens(32)
  }

  @Test
  fun data04_version34OpensThroughTheRealProductionRoomMigrationChain() {
    assertHistoricalVersionOpens(34)
  }

  private fun assertHistoricalVersionOpens(version: Int) {
    val fixture = RoomMigrationFixtures(ApplicationProvider.getApplicationContext<Context>())
    fixture.createPreRoomDatabase(version)

    fixture.openCurrent().useDatabase { db ->
      assertEquals(AppDb.VERSION, db.openHelper.writableDatabase.version)
      db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM content2").use { cursor ->
        assertTrue(cursor.moveToFirst())
        assertEquals(0, cursor.getInt(0))
      }
    }
    fixture.openCurrent().useDatabase { db ->
      assertEquals(AppDb.VERSION, db.openHelper.writableDatabase.version)
    }
  }
}
