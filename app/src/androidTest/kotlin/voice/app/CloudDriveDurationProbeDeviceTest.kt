package voice.app

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Read-only diagnostic for the reported cloud-drive playback defect: the first chapter of a cloud folder plays but
 * later ones show 0:01 and cannot start. Dumps the stored chapter rows for cloud books so their durations can be
 * compared with the file sizes the provider reported.
 */
@RunWith(AndroidJUnit4::class)
class CloudDriveDurationProbeDeviceTest {

  @Test
  fun dumpCloudChapterDurations(): Unit = runBlocking {
    withTimeout(120_000) {
      val context = ApplicationProvider.getApplicationContext<Context>()
      check(context.packageName == "app.timbre.audiobook.validation")
      val db = context.getDatabasePath("autoBookDB")
      check(db.isFile) { "no database at ${db.path}" }
      val evidence = StringBuilder()
      SQLiteDatabase.openDatabase(db.path, null, SQLiteDatabase.OPEN_READONLY).use { database ->
        evidence.appendLine("content2 columns=" + columns(database, "content2"))
        evidence.appendLine("chapters2 columns=" + columns(database, "chapters2"))
        database.rawQuery(
          "SELECT id, name, currentChapter, positionInChapter FROM content2 WHERE id LIKE 'cloud://%'",
          null,
        ).use { cursor ->
          while (cursor.moveToNext()) {
            evidence.appendLine(
              "cloudBook id=${cursor.getString(0)} name=${cursor.getString(1)} " +
                "current=${cursor.getString(2)} position=${cursor.getLong(3)}",
            )
          }
        }
        database.rawQuery(
          "SELECT id, name, duration, fileSize, fileLastModified FROM chapters2 WHERE id LIKE 'cloud://%' " +
            "ORDER BY id LIMIT 40",
          null,
        ).use { cursor ->
          while (cursor.moveToNext()) {
            evidence.appendLine(
              "chapter id=${cursor.getString(0)} name=${cursor.getString(1)} duration=${cursor.getLong(2)} " +
                "size=${cursor.getLong(3)} modified=${cursor.getLong(4)}",
            )
          }
        }
        database.rawQuery(
          "SELECT COUNT(*), SUM(CASE WHEN duration <= 0 THEN 1 ELSE 0 END) FROM chapters2 " +
            "WHERE id LIKE 'cloud://%'",
          null,
        ).use { cursor ->
          if (cursor.moveToNext()) {
            evidence.appendLine("cloudChapters total=${cursor.getLong(0)} zeroDuration=${cursor.getLong(1)}")
          }
        }
      }
      val target = File(context.filesDir, "audit-evidence/CLOUD-playback-durations.txt")
      target.parentFile?.mkdirs()
      target.writeText(evidence.toString())
      Log.i("AuditCloudDuration", evidence.toString())
    }
  }

  private fun columns(
    database: SQLiteDatabase,
    table: String,
  ): List<String> = database.rawQuery("PRAGMA table_info($table)", null).use { cursor ->
    buildList { while (cursor.moveToNext()) add(cursor.getString(1)) }
  }
}
