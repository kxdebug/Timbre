package voice.core.quark

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Cookie
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import voice.core.cloudDrive.CloudDriveAuthenticationException
import voice.core.cloudDrive.CloudDriveEntry
import voice.core.cloudDrive.CloudDriveListing
import voice.core.cloudDrive.CloudDriveLoginResult
import voice.core.cloudDrive.CloudDriveProvider
import voice.core.cloudDrive.CloudDriveRequestException
import voice.core.cloudDrive.CloudDriveStream
import voice.core.cloudDrive.CloudDriveWebAuth
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import voice.core.strings.R as StringsR

@ContributesIntoSet(AppScope::class)
public class QuarkDriveProvider internal constructor(
  client: OkHttpClient,
  private val baseUrl: HttpUrl,
  private val accountUrl: HttpUrl,
) : CloudDriveProvider {
  @Inject
  public constructor() : this(
    OkHttpClient(),
    "https://drive-pc.quark.cn/1/clouddrive/".toHttpUrl(),
    "https://pan.quark.cn/account/info".toHttpUrl(),
  )

  private val client = client.newBuilder()
    .followRedirects(false)
    .followSslRedirects(false)
    .retryOnConnectionFailure(false)
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(30, TimeUnit.SECONDS)
    .callTimeout(45, TimeUnit.SECONDS)
    .build()

  public override val id: String = "quark"
  public override val loginUrl: String = "https://pan.quark.cn/"
  public override val userAgent: String =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
  public override val rootFolderId: String = "0"
  public override val displayNameRes: Int = StringsR.string.cloud_drive_quark
  public override val webAuth: CloudDriveWebAuth = CloudDriveWebAuth(
    allowedDomains = listOf("quark.cn", "uc.cn", "sm.cn"),
    cookieOrigins = listOf("https://pan.quark.cn", "https://drive-pc.quark.cn"),
    clearOrigins = listOf(
      "https://pan.quark.cn",
      "https://drive-pc.quark.cn",
      "https://quark.cn",
      "https://u.quark.cn",
      "https://passport.quark.cn",
      "https://passport.uc.cn",
      "https://uc.cn",
      "https://sm.cn",
    ),
  )

  public override suspend fun login(cookie: String): CloudDriveLoginResult {
    val session = Session(cookie)
    val url = accountUrl.newBuilder().addQueryParameter("fr", "pc").addQueryParameter("platform", "pc").build()
    val response = request(url, session, account = true)
    val data = response["data"] as? JsonObject ?: throw CloudDriveAuthenticationException()
    if (data.isEmpty()) throw CloudDriveAuthenticationException()
    val accountId = (data["uid"] as? JsonPrimitive)?.takeIf { it.isString || it.longOrNull != null }
      ?.contentOrNull?.takeIf { it.isNotBlank() }
      ?: session.values["__uid"]?.takeIf { it.isNotBlank() }
      ?: throw CloudDriveAuthenticationException()
    val name = data.text("nickname") ?: "Quark"
    probe(session)
    return CloudDriveLoginResult(accountId, name, session.cookie())
  }

  /**
   * Cheapest call that proves the drive api accepts the cookie.
   *
   * Login used to list the whole root folder, which walks every page of it and
   * made signing in on a large drive take minutes.
   */
  private suspend fun probe(session: Session) {
    val url = api("file/sort").newBuilder()
      .addQueryParameter("pdir_fid", "0")
      .addQueryParameter("_page", "1")
      .addQueryParameter("_size", "1")
      .addQueryParameter("_fetch_total", "1")
      .build()
    if (request(url, session)["data"] !is JsonObject) invalid()
  }

  public override suspend fun list(
    cookie: String,
    folderId: String,
  ): CloudDriveListing {
    val session = Session(cookie)
    val entries = list(session, folderId)
    return CloudDriveListing(entries, session.refreshed())
  }

  private suspend fun list(
    session: Session,
    folderId: String,
  ): List<CloudDriveEntry> {
    val entries = linkedMapOf<String, CloudDriveEntry>()
    var expectedTotal: Long? = null
    for (page in 1..MAX_PAGES) {
      val url = api("file/sort").newBuilder()
        .addQueryParameter("pdir_fid", folderId)
        .addQueryParameter("_page", page.toString())
        .addQueryParameter("_size", "100")
        .addQueryParameter("_fetch_total", "1")
        .addQueryParameter("fetch_all_file", "1")
        .addQueryParameter("fetch_risk_file_name", "1")
        .addQueryParameter("_sort", "file_type:asc,file_name:asc")
        .build()
      val response = request(url, session)
      val data = response["data"] as? JsonObject ?: invalid()
      val items = data["list"] as? JsonArray ?: invalid()
      val metadata = response["metadata"] as? JsonObject ?: invalid()
      val total = metadata.number("_total") ?: invalid()
      if (total < 0 || total > MAX_PAGES.toLong() * 100 || (expectedTotal != null && expectedTotal != total)) invalid()
      expectedTotal = total
      for (item in items) {
        val file = item as? JsonObject ?: invalid()
        val entry = CloudDriveEntry(
          id = file.text("fid") ?: invalid(),
          name = file.text("file_name") ?: invalid(),
          isDirectory = !((file["file"] as? JsonPrimitive)?.booleanOrNull ?: invalid()),
          size = file.optionalNumber("size"),
          modifiedAt = file.optionalNumber("updated_at"),
        )
        if (entries.put(entry.id, entry) != null) invalid()
      }
      if (entries.size.toLong() == total) return entries.values.toList()
      if (items.isEmpty() || entries.size > total) invalid()
    }
    invalid()
  }

  public override suspend fun resolve(
    cookie: String,
    fileId: String,
  ): CloudDriveStream {
    val session = Session(cookie)
    val body = JsonObject(mapOf("fids" to JsonArray(listOf(JsonPrimitive(fileId))))).toString()
    val response = request(api("file/download"), session, body)
    val data = response["data"] as? JsonArray ?: invalid()
    val rawUrl = (data.firstOrNull() as? JsonObject)?.text("download_url") ?: invalid()
    val url = rawUrl.toHttpUrlOrNull() ?: invalid()
    if (!url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty() || url.port != 443 ||
      TRUSTED_DOMAINS.none { url.host == it || url.host.endsWith(".$it") }
    ) {
      throw CloudDriveRequestException("Untrusted Quark download destination", false)
    }
    return CloudDriveStream(
      url.toString(),
      headers = mapOf("Cookie" to session.cookie(), "Referer" to loginUrl, "User-Agent" to userAgent),
      refreshedCookie = session.refreshed(),
    )
  }

  private fun api(path: String): HttpUrl = (baseUrl.resolve(path) ?: invalid()).newBuilder()
    .addQueryParameter("pr", "ucpro").addQueryParameter("fr", "pc").build()

  private suspend fun request(
    url: HttpUrl,
    session: Session,
    body: String? = null,
    account: Boolean = false,
  ): JsonObject {
    val request = Request.Builder().url(url)
      .header("Cookie", session.cookie())
      .header("Referer", loginUrl)
      .header("User-Agent", userAgent)
      .header("Accept", "application/json")
      .apply { if (body != null) post(body.toRequestBody("application/json".toMediaType())) }
      .build()
    // Read and close on OkHttp's thread; cancellation also interrupts body reads.
    return suspendCancellableCoroutine { continuation ->
      val call = client.newCall(request)
      continuation.invokeOnCancellation { call.cancel() }
      call.enqueue(object : Callback {
        override fun onFailure(
          call: Call,
          e: IOException,
        ) {
          continuation.resumeWithException(CloudDriveRequestException("Quark request failed", true))
        }

        override fun onResponse(
          call: Call,
          response: Response,
        ) {
          try {
            val result = response.use {
              if (it.code == 401 || it.code == 403) throw CloudDriveAuthenticationException()
              if (!it.isSuccessful) throw CloudDriveRequestException("Quark HTTP error ${it.code}", it.code == 408 || it.code in 500..599)
              val source = it.body.source()
              if (source.request(MAX_RESPONSE_BYTES + 1)) invalid()
              val bytes = source.readByteArray()
              val json = try {
                Json.parseToJsonElement(bytes.decodeToString()) as? JsonObject ?: invalid()
              } catch (_: IllegalArgumentException) {
                invalid()
              }
              validate(json, account)
              session.merge(it)
              json
            }
            continuation.resume(result)
          } catch (error: IOException) {
            continuation.resumeWithException(
              if (error is CloudDriveAuthenticationException ||
                error is CloudDriveRequestException
              ) {
                error
              } else {
                CloudDriveRequestException("Quark request or response failed", true)
              },
            )
          }
        }
      })
    }
  }

  private fun validate(
    json: JsonObject,
    account: Boolean,
  ) {
    val status = if ("status" in json) json.number("status") ?: invalid() else null
    val code = if (account && (json["code"] as? JsonPrimitive)?.contentOrNull == "OK") {
      if ((json["success"] as? JsonPrimitive)?.booleanOrNull != true) invalid()
      0L
    } else if ("code" in json) {
      json.number("code") ?: invalid()
    } else {
      null
    }
    if (status == 401L || status == 403L || code == 401L || code == 403L) throw CloudDriveAuthenticationException()
    if (status != null && status !in 200L..299L) invalid()
    if (code != null && code != 0L) invalid()
    if ("success" in json && (json["success"] as? JsonPrimitive)?.booleanOrNull != true) invalid()
    // The account endpoint can return just data; drive endpoints require their envelope.
    if (!account && (status == null || code == null)) invalid()
  }

  private class Session(private val original: String) {
    val values = linkedMapOf<String, String>()
    private var changed = false

    init {
      if (original.isBlank() || original.any { it.code < 32 || it.code >= 127 }) throw CloudDriveAuthenticationException()
      original.split(';').filter { it.isNotBlank() }.forEach { part ->
        val pair = part.trim().split('=', limit = 2)
        if (pair.size != 2 || !COOKIE_NAME.matches(pair[0])) throw CloudDriveAuthenticationException()
        values[pair[0]] = pair[1]
      }
    }

    fun cookie(): String = values.entries.joinToString("; ") { "${it.key}=${it.value}" }
    fun refreshed(): String? = if (changed) cookie() else null

    fun merge(response: Response) {
      for (header in response.headers.values("Set-Cookie")) {
        val parsed = Cookie.parse(response.request.url, header) ?: continue
        if (parsed.expiresAt <= System.currentTimeMillis()) {
          if (values.remove(parsed.name) != null) changed = true
        } else if (values.put(parsed.name, parsed.value) != parsed.value) {
          changed = true
        }
      }
    }
  }

  private companion object {
    const val MAX_PAGES = 10_000
    const val MAX_RESPONSE_BYTES = 4L * 1024 * 1024
    val TRUSTED_DOMAINS = setOf("quark.cn", "uc.cn")
    val COOKIE_NAME = Regex("[!#$%&'*+.^_`|~0-9A-Za-z-]+")
    fun invalid(): Nothing = throw CloudDriveRequestException("Invalid Quark response", false)
    fun JsonObject.text(key: String): String? = (get(key) as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    fun JsonObject.number(key: String): Long? = (get(key) as? JsonPrimitive)?.longOrNull
    fun JsonObject.optionalNumber(key: String): Long = if (key in this) {
      (number(key) ?: invalid()).also { if (it < 0) invalid() }
    } else {
      0L
    }
  }
}
