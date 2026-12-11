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
import org.junit.Test
import org.junit.runner.RunWith
import voice.core.cloudDrive.CloudDriveLibrary
import voice.core.common.rootGraphAs
import java.io.File

/**
 * CLOUD-02 evidence probe: browses the real Tianyi account the user logged in on this device through the
 * production [CloudDriveLibrary], so the vendor listing response is exercised by the same code path the app uses.
 * Read-only: only listing calls are made, nothing is uploaded, moved or deleted.
 */
@RunWith(AndroidJUnit4::class)
class Cloud02RealListingProbeDeviceTest {

  @Inject
  lateinit var library: CloudDriveLibrary

  private val json = Json { ignoreUnknownKeys = true }

  @Test
  fun browseRealTianyiRootAndPersonalFolder(): Unit = runBlocking {
    withTimeout(180_000) {
      val context = ApplicationProvider.getApplicationContext<Context>()
      check(context.packageName == "app.timbre.audiobook.validation") {
        "Never probe a real account from the user package"
      }
      rootGraphAs<TestGraph>().inject(this@Cloud02RealListingProbeDeviceTest)

      val settings = File(context.noBackupFilesDir, "cloudDrive/settings.json")
      check(settings.isFile) { "No cloud drive state on this device" }
      val accounts = (json.parseToJsonElement(settings.readText()).jsonObject["accounts"] as? JsonArray)
        ?.map { it.jsonObject } ?: error("no accounts array")
      val tianyi = accounts.firstOrNull {
        it["providerId"]?.jsonPrimitive?.content == "tianyi" &&
          (it["encryptedCookie"]?.jsonPrimitive?.content ?: "").isNotEmpty()
      } ?: error("no logged-in tianyi account")
      val accountId = tianyi["id"]!!.jsonPrimitive.content
      val displayName = tianyi["name"]?.jsonPrimitive?.content.orEmpty()

      val evidence = StringBuilder()
      evidence.appendLine("accountId=$accountId displayName=$displayName")
      evidence.appendLine("providers=${library.providers.map { it.id }}")

      val root = library.browse(accountId, "root")
      evidence.appendLine("root count=${root.size} entries=${root.joinToString(" | ") { it.id + ':' + it.name + ':' + it.isDirectory }}")

      val personal = root.firstOrNull { it.id == "-11" }
      if (personal != null) {
        val children = library.browse(accountId, "-11")
        evidence.appendLine("personal count=${children.size}")
        children.take(40).forEach { entry ->
          evidence.appendLine("  child id=${entry.id} name=${entry.name} dir=${entry.isDirectory} size=${entry.size}")
        }
      }
      val family = root.filter { it.id.startsWith("family:") }
      for (space in family) {
        val children = runCatching { library.browse(accountId, space.id) }
        evidence.appendLine(
          "family ${space.id} ${space.name} -> ${children.getOrNull()?.size} (${children.exceptionOrNull()?.javaClass?.simpleName})",
        )
      }

      // Find a folder with more than one page of entries so the vendor `count` field can be compared with the
      // actual page payload. Breadth-first over directories, bounded to keep the probe read-only and short.
      val queue = ArrayDeque(listOf("-11"))
      val visited = mutableSetOf<String>()
      var largest = 0 to ""
      while (queue.isNotEmpty() && visited.size < 40) {
        val folder = queue.removeFirst()
        if (!visited.add(folder)) continue
        val entries = runCatching { library.browse(accountId, folder) }.getOrNull() ?: continue
        if (entries.size > largest.first) largest = entries.size to folder
        evidence.appendLine("walk folder=$folder entries=${entries.size}")
        entries.filter { it.isDirectory }.take(4).forEach { queue.addLast(it.id) }
      }
      evidence.appendLine("largestFolder=${largest.second} size=${largest.first} pageSize=100 multiPage=${largest.first >= 100}")

      val target = File(context.filesDir, "audit-evidence/CLOUD-02-real-listing.txt")
      target.parentFile?.mkdirs()
      target.writeText(evidence.toString())
      Log.i("AuditCloud02", evidence.toString())
    }
  }
}
