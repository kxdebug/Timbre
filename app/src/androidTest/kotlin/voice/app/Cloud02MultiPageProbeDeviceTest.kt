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
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Test
import org.junit.runner.RunWith
import voice.core.cloudDrive.CloudDriveLibrary
import voice.core.cloudDrive.CloudDriveSecrets
import voice.core.common.rootGraphAs
import java.io.File
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * CLOUD-02 multi-page probe. The user authorized creating 105 empty folders under one Tianyi directory and
 * deleting them afterwards, so a real listing larger than the production page size (100) exists and the vendor
 * `count` field can be compared with the actual page payloads. Only empty folders are created; no user file is
 * uploaded, moved or removed, and every created folder is deleted at the end of the test.
 */
@RunWith(AndroidJUnit4::class)
class Cloud02MultiPageProbeDeviceTest {

  @Inject
  lateinit var library: CloudDriveLibrary

  @Inject
  lateinit var secrets: CloudDriveSecrets

  private val json = Json { ignoreUnknownKeys = true }
  private val client = OkHttpClient()

  @Test
  fun createListAndRemoveMultiPageFolderSet(): Unit = runBlocking {
    withTimeout(900_000) {
      val context = ApplicationProvider.getApplicationContext<Context>()
      check(context.packageName == "app.timbre.audiobook.validation")
      rootGraphAs<TestGraph>().inject(this@Cloud02MultiPageProbeDeviceTest)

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

      val evidence = StringBuilder()
      val prefix = "timbre-c02-"
      val before = library.browse(accountId, "-11").size
      evidence.appendLine("baselineEntries=$before prefix=$prefix")

      val created = mutableListOf<String>()
      var createFailure: String? = null
      for (index in 1..105) {
        val name = "$prefix${index.toString().padStart(3, '0')}"
        val id = runCatching { createFolder(cookie, "-11", name) }.getOrElse { error ->
          createFailure = error.javaClass.simpleName + ": " + (error.message ?: "")
          null
        }
        if (id != null) created += id
        if (createFailure != null) break
      }
      evidence.appendLine("created=${created.size} createFailure=$createFailure")
      evidence.appendLine("tokenTrace=$tokenTrace")
      // Diagnose the cookie itself: the provider reaches this endpoint successfully, so a mismatch here means the
      // decrypted cookie differs from what the app uses.
      val probeUrl = "https://api.cloud.189.cn/api/open/file/listFiles.action" +
        "?folderId=-11&pageNum=1&pageSize=1&mediaType=0&iconOption=5&orderBy=lastOpTime&descending=false"
      val viaCookie = client.newCall(
        Request.Builder().url(probeUrl)
          .header("Cookie", cookie)
          .header("Referer", "https://cloud.189.cn/web/main/file/folder/-11")
          .header("User-Agent", UA)
          .header("Accept", "application/json;charset=UTF-8").build(),
      ).execute().use { response -> response.code.toString() + " " + response.body.string().take(200) }
      evidence.appendLine("rawListWithCookie=$viaCookie cookieLength=${cookie.length}")

      if (created.size >= 101) {
        for (page in 1..2) {
          val body = rawList(cookie, "-11", page)
          val parsed = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
          val fileListAo = parsed?.get("fileListAO") as? JsonObject
          val folders = (fileListAo?.get("folderList") as? JsonArray)?.size ?: -1
          val files = (fileListAo?.get("fileList") as? JsonArray)?.size ?: -1
          evidence.appendLine(
            "page=$page resCode=${parsed?.get("res_code")} count=${fileListAo?.get("count")} " +
              "folders=$folders files=$files pageItems=${folders + files}",
          )
        }
        val listed = library.browse(accountId, "-11")
        evidence.appendLine("browseTotal=${listed.size} mineListed=${listed.count { it.name.startsWith(prefix) }}")
      }

      var deleted = 0
      for (id in created) {
        if (runCatching { deleteFolder(cookie, id) }.getOrDefault(false)) deleted += 1
      }
      val after = library.browse(accountId, "-11")
      evidence.appendLine(
        "deleted=$deleted leftover=${after.count { it.name.startsWith(prefix) }} baselineAfter=${after.size}",
      )

      val target = File(context.filesDir, "audit-evidence/CLOUD-02-multipage.txt")
      target.parentFile?.mkdirs()
      target.writeText(evidence.toString())
      Log.i("AuditCloud02Multi", evidence.toString())
      check(deleted == created.size) { "cleanup incomplete: deleted=$deleted created=${created.size}" }
      check(after.none { it.name.startsWith(prefix) }) { "folders left behind" }
    }
  }

  private fun createFolder(
    cookie: String,
    parentId: String,
    name: String,
  ): String {
    val params = linkedMapOf(
      "folderId" to parentId,
      "folderName" to name,
    )
    val url = "https://api.cloud.189.cn/api/open/file/createFolder.action" +
      "?folderId=$parentId&folderName=${URLEncoder.encode(name, "UTF-8")}"
    val request = signedRequest(cookie, url, params, "https://cloud.189.cn/web/main/file/folder/$parentId")
    client.newCall(request).execute().use { response ->
      val body = response.body.string()
      val id = Regex("\"id\"\\s*:\\s*\"?(-?\\d+)\"").find(body)?.groupValues?.get(1)
      return id ?: throw IllegalStateException("no id in: " + body.take(240))
    }
  }

  private fun deleteFolder(
    cookie: String,
    folderId: String,
  ): Boolean {
    val taskInfo = """[{"fileId":"$folderId","fileName":"timbre-c02","isFolder":1}]"""
    val params = linkedMapOf("fileId" to folderId, "taskInfos" to taskInfo)
    val url = "https://api.cloud.189.cn/api/open/file/deleteFile.action?fileId=$folderId" +
      "&taskInfos=${URLEncoder.encode(taskInfo, "UTF-8")}"
    val request = signedRequest(cookie, url, params, "https://cloud.189.cn/web/main/file/folder/-11")
    return client.newCall(request).execute().use { response ->
      response.body.string().contains("\"res_code\":0")
    }
  }

  /** Mirrors the provider's signed request: MD5 over the sorted "key=value" pairs, plus the access token. */
  private fun signedRequest(
    cookie: String,
    url: String,
    params: Map<String, String>,
    referer: String,
  ): Request {
    val accessToken = accessToken(cookie) ?: error("no access token")
    val timestamp = System.currentTimeMillis().toString()
    val signed = params.toMutableMap().apply {
      put("Timestamp", timestamp)
      put("AccessToken", accessToken)
    }
    val canonical = signed.entries.map { "${it.key}=${it.value}" }.sorted().joinToString("&")
    val signature = MessageDigest.getInstance("MD5")
      .digest(canonical.toByteArray(Charsets.UTF_8))
      .joinToString("") { "%02x".format(it) }
    return Request.Builder().url(url)
      .header("Cookie", cookie)
      .header("Sign-Type", "1")
      .header("Timestamp", timestamp)
      .header("Accesstoken", accessToken)
      .header("Signature", signature)
      .header("Referer", referer)
      .header("User-Agent", UA)
      .header("Accept", "application/json;charset=UTF-8")
      .post("".toRequestBody("application/x-www-form-urlencoded".toMediaType()))
      .build()
  }

  private var cachedToken: String? = null

  private fun accessToken(cookie: String): String? {
    cachedToken?.let { return it }
    val briefUrl = "https://api.cloud.189.cn/api/portal/v2/getUserBriefInfo.action"
    val brief = client.newCall(
      Request.Builder().url(briefUrl)
        .header("Cookie", cookie).header("Referer", "https://cloud.189.cn/web/main")
        .header("User-Agent", UA).header("Accept", "application/json;charset=UTF-8").build(),
    ).execute().use { it.body.string() }
    tokenTrace.appendLine("brief=" + brief.take(300))
    val sessionKey = Regex("\"sessionKey\"\\s*:\\s*\"([^\"]+)\"").find(brief)?.groupValues?.get(1) ?: return null
    val tokenUrl = "https://api.cloud.189.cn/api/open/oauth2/getAccessTokenBySsKey.action" +
      "?sessionKey=${URLEncoder.encode(sessionKey, "UTF-8")}"
    val timestamp = System.currentTimeMillis().toString()
    val canonical = listOf("AppKey=$WEB_APP_KEY", "Timestamp=$timestamp").sorted().joinToString("&")
    val signature = MessageDigest.getInstance("MD5")
      .digest(canonical.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    val token = client.newCall(
      Request.Builder().url(tokenUrl)
        .header("Cookie", cookie).header("Sign-Type", "1").header("Timestamp", timestamp)
        .header("AppKey", WEB_APP_KEY).header("Signature", signature)
        .header("Referer", "https://cloud.189.cn/web/main").header("User-Agent", UA)
        .header("Accept", "application/json;charset=UTF-8").build(),
    ).execute().use { it.body.string() }
    tokenTrace.appendLine("token=" + token.take(300))
    val value = Regex("\"accessToken\"\\s*:\\s*\"([^\"]+)\"").find(token)?.groupValues?.get(1)
    cachedToken = value
    return value
  }

  private val tokenTrace = StringBuilder()

  private fun rawList(
    cookie: String,
    folderId: String,
    page: Int,
  ): String {
    val url = "https://api.cloud.189.cn/api/open/file/listFiles.action" +
      "?folderId=$folderId&pageNum=$page&pageSize=100&mediaType=0&iconOption=5" +
      "&orderBy=lastOpTime&descending=false"
    val request = Request.Builder().url(url)
      .header("Cookie", cookie)
      .header("Referer", "https://cloud.189.cn/web/main/file/folder/$folderId")
      .header("User-Agent", UA)
      .header("Accept", "application/json;charset=UTF-8")
      .build()
    return client.newCall(request).execute().use { response -> response.body.string() }
  }

  private companion object {
    const val WEB_APP_KEY = "600100422"
    const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
      "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
  }
}
