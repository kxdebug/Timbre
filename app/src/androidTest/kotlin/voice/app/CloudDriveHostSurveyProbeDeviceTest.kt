package voice.app

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.junit.runner.RunWith
import voice.core.cloudDrive.CloudDriveLibrary
import voice.core.common.rootGraphAs
import java.io.File

/**
 * Collects the real download hosts Tianyi hands out for many files, so the trusted-domain rule can be written from
 * observed data instead of guessed provincial domain names. Read-only: each resolve only asks for the link.
 */
@RunWith(AndroidJUnit4::class)
class CloudDriveHostSurveyProbeDeviceTest {

  @Inject
  lateinit var library: CloudDriveLibrary

  @Test
  fun surveyDownloadHostsAcrossBothBooks(): Unit = runBlocking {
    withTimeout(600_000) {
      val context = ApplicationProvider.getApplicationContext<Context>()
      check(context.packageName == "app.timbre.audiobook.validation")
      rootGraphAs<TestGraph>().inject(this@CloudDriveHostSurveyProbeDeviceTest)
      val chapterIds = mutableListOf<String>()
      SQLiteDatabase.openDatabase(
        context.getDatabasePath("autoBookDB").path,
        null,
        SQLiteDatabase.OPEN_READONLY,
      ).use { database ->
        database.rawQuery(
          "SELECT id FROM chapters2 WHERE id LIKE 'cloud://tianyi/%' ORDER BY id",
          null,
        ).use { cursor ->
          while (cursor.moveToNext() && chapterIds.size < 60) chapterIds += cursor.getString(0)
        }
      }
      val evidence = StringBuilder()
      evidence.appendLine("sampledChapters=${chapterIds.size}")
      val hosts = linkedMapOf<String, Int>()
      val failures = linkedMapOf<String, Int>()
      for (value in chapterIds) {
        val attempt = runCatching { library.resolve(Uri.parse(value), forceRefresh = true) }
        attempt.fold(
          onSuccess = { stream ->
            val host = Uri.parse(stream.url).host.orEmpty()
            hosts[host] = (hosts[host] ?: 0) + 1
          },
          onFailure = { error ->
            val key = error.javaClass.simpleName + ": " + (error.message ?: "")
            failures[key] = (failures[key] ?: 0) + 1
          },
        )
      }
      evidence.appendLine("--- distinctHosts=${hosts.size}")
      hosts.entries.sortedByDescending { it.value }.forEach { (host, count) ->
        evidence.appendLine("host=$host count=$count")
      }
      evidence.appendLine("--- failures=${failures.size}")
      failures.entries.sortedByDescending { it.value }.forEach { (reason, count) ->
        evidence.appendLine("failure=$reason count=$count")
      }
      val target = File(context.filesDir, "audit-evidence/CLOUD-host-survey.txt")
      target.parentFile?.mkdirs()
      target.writeText(evidence.toString())
      Log.i("AuditCloudHostSurvey", evidence.toString())
    }
  }
}
