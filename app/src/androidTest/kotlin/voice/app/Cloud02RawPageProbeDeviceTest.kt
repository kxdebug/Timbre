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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import org.junit.Test
import org.junit.runner.RunWith
import voice.core.cloudDrive.CloudDriveLibrary
import voice.core.cloudDrive.CloudDriveSecrets
import voice.core.common.rootGraphAs
import voice.core.tianyi.TianyiDriveProvider
import java.io.File

/**
 * CLOUD-02 raw-response probe. Walks the real Tianyi account and, for every listing the production provider
 * requests, records the vendor's raw `fileListAO` shape (declared `count` next to the actual page payload) via an
 * OkHttp interceptor. That compares the vendor contract with what the app actually receives, using the production
 * request path rather than a hand-written one. Read-only: only listing endpoints are requested.
 */
@RunWith(AndroidJUnit4::class)
class Cloud02RawPageProbeDeviceTest {

  @Inject
  lateinit var library: CloudDriveLibrary

  @Inject
  lateinit var secrets: CloudDriveSecrets

  private val json = Json { ignoreUnknownKeys = true }
  private val captures = mutableListOf<String>()

  @Test
  fun captureRawListingPagesForLargeFolders(): Unit = runBlocking {
    withTimeout(600_000) {
      val context = ApplicationProvider.getApplicationContext<Context>()
      check(context.packageName == "app.timbre.audiobook.validation")
      rootGraphAs<TestGraph>().inject(this@Cloud02RawPageProbeDeviceTest)

      val settings = File(context.noBackupFilesDir, "cloudDrive/settings.json")
      val accounts = (json.parseToJsonElement(settings.readText()).jsonObject["accounts"] as? JsonArray)
        ?.map { it.jsonObject } ?: error("no accounts")
      val account = accounts.first {
        it["providerId"]?.jsonPrimitive?.content == "tianyi" &&
          (it["encryptedCookie"]?.jsonPrimitive?.content ?: "").isNotEmpty()
      }
      val accountId = account["id"]!!.jsonPrimitive.content
      val cookie = secrets.decrypt(account["encryptedCookie"]!!.jsonPrimitive.content)
        ?: error("cannot decrypt cookie")

      val recording = OkHttpClient.Builder().addInterceptor(
        Interceptor { chain ->
          val response = chain.proceed(chain.request())
          val url = chain.request().url
          if (url.encodedPath.endsWith("listFiles.action")) {
            val body = response.peekBody(2_000_000).string()
            captures += describe(url.queryParameter("folderId"), url.queryParameter("pageNum"), body)
          }
          response
        },
      ).build()
      val provider = TianyiDriveProvider(recording)

      val evidence = StringBuilder()
      // Walk the personal tree and every family space; record any folder whose listing spans pages.
      val queue = ArrayDeque(listOf("-11"))
      val visited = mutableSetOf<String>()
      var largest = 0 to ""
      while (queue.isNotEmpty() && visited.size < 120) {
        val folder = queue.removeFirst()
        if (!visited.add(folder)) continue
        val listing = runCatching { provider.list(cookie, folder) }.getOrNull() ?: continue
        if (listing.entries.size > largest.first) largest = listing.entries.size to folder
        evidence.appendLine("folder=$folder entries=${listing.entries.size}")
        listing.entries.filter { it.isDirectory }.forEach { queue.addLast(it.id) }
      }
      evidence.appendLine("largestFolder=${largest.second} size=${largest.first} pageSize=100 multiPage=${largest.first >= 100}")

      // Family spaces too: the user may have uploaded the large folder there.
      for (familyId in familySpaceIds()) {
        val listing = runCatching { provider.list(cookie, familyId) }.getOrNull() ?: continue
        evidence.appendLine("family=$familyId entries=${listing.entries.size}")
        listing.entries.filter { it.isDirectory }.take(20).forEach { entry ->
          val children = runCatching { provider.list(cookie, entry.id) }.getOrNull() ?: return@forEach
          evidence.appendLine("familyChild=${entry.id} ${entry.name} entries=${children.entries.size}")
          if (children.entries.size > largest.first) largest = children.entries.size to entry.id
        }
      }

      evidence.appendLine("--- raw pages captured (${captures.size}) ---")
      captures.forEach { evidence.appendLine(it) }

      val target = File(context.filesDir, "audit-evidence/CLOUD-02-raw-pages.txt")
      target.parentFile?.mkdirs()
      target.writeText(evidence.toString())
      Log.i("AuditCloud02Raw", evidence.toString())
    }
  }

  private fun familySpaceIds(): List<String> = runCatching {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val settings = File(context.noBackupFilesDir, "cloudDrive/settings.json")
    val state = json.parseToJsonElement(settings.readText()).jsonObject
    val entries = state["entries"] as? JsonObject ?: return emptyList()
    entries.keys.mapNotNull { key ->
      Regex("cloud://tianyi/[^/]+/(family:[^/]+)").find(key)?.groupValues?.get(1)
    }.distinct()
  }.getOrDefault(emptyList())

  private fun describe(
    folderId: String?,
    page: String?,
    body: String,
  ): String {
    val parsed = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
    val fileListAo = parsed?.get("fileListAO") as? JsonObject
    if (fileListAo == null) {
      return "folder=$folderId page=$page resCode=${parsed?.get("res_code")} error=${parsed?.get("errorCode")} " +
        "body=${body.take(120)}"
    }
    val folders = (fileListAo["folderList"] as? JsonArray)?.size ?: -1
    val files = (fileListAo["fileList"] as? JsonArray)?.size ?: -1
    return "folder=$folderId page=$page count=${fileListAo["count"]} folders=$folders files=$files " +
      "pageItems=${folders + files} keys=${fileListAo.keys.sorted()}"
  }
}
