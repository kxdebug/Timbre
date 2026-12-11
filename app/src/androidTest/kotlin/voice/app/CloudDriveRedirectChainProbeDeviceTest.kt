package voice.app

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Test
import org.junit.runner.RunWith
import voice.core.cloudDrive.CloudDriveLibrary
import voice.core.cloudDrive.CloudDriveSecrets
import voice.core.common.rootGraphAs
import voice.core.tianyi.TianyiDriveProvider
import java.io.File

/**
 * Answers "why does the first cloud book play but the second one not" with evidence: records the raw
 * `fileDownloadUrl` the vendor returns for each file and the whole redirect chain it follows, so the two books can
 * be compared side by side instead of assumed to be identical.
 */
@RunWith(AndroidJUnit4::class)
class CloudDriveRedirectChainProbeDeviceTest {

  @Inject
  lateinit var library: CloudDriveLibrary

  @Inject
  lateinit var secrets: CloudDriveSecrets

  private val json = Json { ignoreUnknownKeys = true }

  @Test
  fun compareRedirectChainsOfBothBooks(): Unit = runBlocking {
    withTimeout(240_000) {
      val context = ApplicationProvider.getApplicationContext<Context>()
      check(context.packageName == "app.timbre.audiobook.validation")
      rootGraphAs<TestGraph>().inject(this@CloudDriveRedirectChainProbeDeviceTest)
      val accounts = (
        json.parseToJsonElement(
          File(context.noBackupFilesDir, "cloudDrive/settings.json").readText(),
        ).jsonObject["accounts"] as? JsonArray
        )?.map { it.jsonObject } ?: error("no accounts")
      val account = accounts.first {
        it["providerId"]?.jsonPrimitive?.content == "tianyi" &&
          (it["encryptedCookie"]?.jsonPrimitive?.content ?: "").isNotEmpty()
      }
      val cookie = secrets.decrypt(account["encryptedCookie"]!!.jsonPrimitive.content) ?: error("no cookie")

      val evidence = StringBuilder()
      // The chapter from each book that the user compared.
      val targets = linkedMapOf(
        "岩中花述 (plays)" to "223851290603491107",
        "我们都是坏孩子 (did not play)" to "524851290801833308",
      )
      for ((label, fileId) in targets) {
        evidence.appendLine("=== $label fileId=$fileId")
        // 1. What URL does the vendor's own API hand out for this file?
        val apiUrl = "https://api.cloud.189.cn/api/open/file/getFileDownloadUrl.action?fileId=$fileId"
        val raw = client().newCall(
          Request.Builder().url(apiUrl)
            .header("Cookie", cookie)
            .header("Referer", "https://cloud.189.cn/web/main/file/folder/-11")
            .header("User-Agent", UA)
            .header("Accept", "application/json;charset=UTF-8").build(),
        ).execute().use { it.body.string() }
        val downloadUrl = Regex("\"fileDownloadUrl\"\\s*:\\s*\"([^\"]+)\"").find(raw)?.groupValues?.get(1)
        evidence.appendLine("vendorFileDownloadUrl=${downloadUrl?.take(160)}")

        // 2. Follow that URL without following redirects, recording every hop.
        if (downloadUrl != null) {
          var current = downloadUrl.replace("&amp;", "&").let { if (it.startsWith("//")) "https:$it" else it }
          repeat(6) { hop ->
            val request = Request.Builder().url(current)
              .header("Cookie", cookie)
              .header("Referer", "https://cloud.189.cn/")
              .header("User-Agent", UA)
              .header("Range", "bytes=0-0")
              .get().build()
            val response = runCatching {
              client().newBuilder().followRedirects(false).followSslRedirects(false).build()
                .newCall(request).execute()
            }.getOrElse { error ->
              evidence.appendLine("hop$hop EXCEPTION ${error.javaClass.simpleName}: ${error.message}")
              return@repeat
            }
            response.use { result ->
              val host = result.request.url.host
              val location = result.header("Location")
              val locationHost = location?.let { raw -> runCatching { raw.toHttpUrl().host }.getOrNull() }
              evidence.appendLine(
                "hop$hop code=${result.code} host=$host path=${result.request.url.encodedPath.take(40)} " +
                  "locationHost=$locationHost",
              )
              if (result.code !in setOf(301, 302, 303, 307, 308) || location == null) return@repeat
              current = result.request.url.resolve(location)?.toString() ?: return@repeat
            }
          }
        }
      }
      val target = File(context.filesDir, "audit-evidence/CLOUD-redirect-chains.txt")
      target.parentFile?.mkdirs()
      target.writeText(evidence.toString())
      Log.i("AuditCloudRedirect", evidence.toString())
    }
  }

  private var cached: OkHttpClient? = null

  private fun client(): OkHttpClient = cached ?: OkHttpClient().also { cached = it }

  private companion object {
    const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
      "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
  }
}
