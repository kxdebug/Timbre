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
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Test
import org.junit.runner.RunWith
import voice.core.cloudDrive.CloudDriveLibrary
import voice.core.common.rootGraphAs
import java.io.File

/**
 * Answers whether the resolved CDN URL still needs the Tianyi session cookie. If the link is pre-signed, the cookie
 * is unnecessary - and then trusting more CDN hosts stops meaning "hand the login cookie to that host", which is the
 * real risk behind widening the download-domain allow-list. Read-only: fetches a single byte.
 */
@RunWith(AndroidJUnit4::class)
class CloudDriveCookieNecessityProbeDeviceTest {

  @Inject
  lateinit var library: CloudDriveLibrary

  private val client = OkHttpClient()

  @Test
  fun checkWhetherCdnNeedsTheSessionCookie(): Unit = runBlocking {
    withTimeout(240_000) {
      val context = ApplicationProvider.getApplicationContext<Context>()
      check(context.packageName == "app.timbre.audiobook.validation")
      rootGraphAs<TestGraph>().inject(this@CloudDriveCookieNecessityProbeDeviceTest)
      val ids = mutableListOf<String>()
      SQLiteDatabase.openDatabase(
        context.getDatabasePath("autoBookDB").path,
        null,
        SQLiteDatabase.OPEN_READONLY,
      ).use { database ->
        database.rawQuery("SELECT id FROM chapters2 WHERE id LIKE 'cloud://tianyi/%' ORDER BY id", null)
          .use { cursor -> while (cursor.moveToNext() && ids.size < 3) ids += cursor.getString(0) }
      }
      val evidence = StringBuilder()
      for (value in ids) {
        val stream = runCatching { library.resolve(Uri.parse(value), forceRefresh = true) }
          .getOrElse { error ->
            evidence.appendLine("resolveFail $value ${error.javaClass.simpleName}: ${error.message}")
            return@getOrElse null
          } ?: continue
        val host = Uri.parse(stream.url).host.orEmpty()
        evidence.appendLine("=== $value host=$host")
        evidence.appendLine("resolvedHeaderKeys=${stream.headers.keys}")
        // Does the URL itself carry a signature/token?
        val query = Uri.parse(stream.url).queryParameterNames
        evidence.appendLine("urlQueryParams=$query")
        for ((label, withCookie) in listOf("withoutCookie" to false, "withCookie" to true)) {
          val builder = Request.Builder().url(stream.url).header("Range", "bytes=0-0")
          stream.headers.forEach { (name, headerValue) ->
            if (!name.equals("Cookie", true)) builder.header(name, headerValue)
          }
          if (withCookie) stream.headers["Cookie"]?.let { builder.header("Cookie", it) }
          val outcome = runCatching {
            client.newCall(builder.get().build()).execute().use { response ->
              response.code.toString() + " bytes=" + (response.body.contentLength())
            }
          }.getOrElse { error -> "EXCEPTION " + error.javaClass.simpleName + ": " + error.message }
          evidence.appendLine("$label -> $outcome")
        }
      }
      val target = File(context.filesDir, "audit-evidence/CLOUD-cookie-necessity.txt")
      target.parentFile?.mkdirs()
      target.writeText(evidence.toString())
      Log.i("AuditCloudCookie", evidence.toString())
    }
  }
}
