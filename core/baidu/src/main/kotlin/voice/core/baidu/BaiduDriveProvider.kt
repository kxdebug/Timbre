package voice.core.baidu

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Cookie
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import voice.core.cloudDrive.CloudDriveAuthenticationException
import voice.core.cloudDrive.CloudDriveEntry
import voice.core.cloudDrive.CloudDriveHttpClient
import voice.core.cloudDrive.CloudDriveListing
import voice.core.cloudDrive.CloudDriveLoginResult
import voice.core.cloudDrive.CloudDriveProvider
import voice.core.cloudDrive.CloudDriveRequestException
import voice.core.cloudDrive.CloudDriveStream
import voice.core.cloudDrive.CloudDriveWebAuth
import voice.core.logging.api.Logger
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import voice.core.strings.R as StringsR

@ContributesIntoSet(AppScope::class)
public class BaiduDriveProvider internal constructor(
  client: OkHttpClient,
  private val panBaseUrl: HttpUrl,
  private val pcsBaseUrl: HttpUrl,
  private val trustedUrlCheck: (HttpUrl) -> Boolean = ::isTrustedDownloadUrl,
) : CloudDriveProvider {
  @Inject
  public constructor(@CloudDriveHttpClient client: OkHttpClient) : this(
    client = client,
    panBaseUrl = "https://pan.baidu.com/".toHttpUrl(),
    pcsBaseUrl = "https://d.pcs.baidu.com/".toHttpUrl(),
  )

  private val client = client.newBuilder()
    .followRedirects(false)
    .followSslRedirects(false)
    .retryOnConnectionFailure(false)
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(30, TimeUnit.SECONDS)
    .callTimeout(45, TimeUnit.SECONDS)
    .build()

  public override val id: String = "baidu"
  public override val loginUrl: String = "https://pan.baidu.com/"
  public override val userAgent: String =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
  public override val rootFolderId: String = ROOT_ID
  public override val displayNameRes: Int = StringsR.string.cloud_drive_baidu
  public override val webAuth: CloudDriveWebAuth = CloudDriveWebAuth(
    allowedDomains = listOf("baidu.com", "baidupcs.com"),
    cookieOrigins = listOf(
      "https://baidu.com",
      "https://passport.baidu.com",
      "https://wappass.baidu.com",
      "https://pan.baidu.com",
    ),
    clearOrigins = listOf(
      "https://pan.baidu.com",
      "https://passport.baidu.com",
      "https://wappass.baidu.com",
      "https://baidu.com",
      "https://d.pcs.baidu.com",
    ),
  )

  public override suspend fun login(cookie: String): CloudDriveLoginResult {
    val session = Session(cookie)
    val url = panApi("api/loginStatus").newBuilder()
      .addQueryParameter("clienttype", "0")
      .addQueryParameter("app_id", APP_ID)
      .addQueryParameter("web", "1")
      .build()
    val response = requestJson(url, session)
    val info = response["login_info"] as? JsonObject ?: throw CloudDriveAuthenticationException()
    if (info.isEmpty()) throw CloudDriveAuthenticationException()
    val accountId = info.idText("uk")?.takeIf(::isDigits) ?: throw CloudDriveAuthenticationException()
    val name = info.text("username") ?: accountId
    probe(session)
    return CloudDriveLoginResult(accountId, name, session.cookie())
  }

  /** Cheapest call that proves the list API accepts the cookie. */
  private suspend fun probe(session: Session) {
    val url = listUrl("/", page = 1, num = 1)
    if (requestJson(url, session)["list"] !is JsonArray) invalid()
  }

  public override suspend fun list(
    cookie: String,
    folderId: String,
  ): CloudDriveListing {
    val session = Session(cookie)
    val entries = listFolder(session, folderId)
    return CloudDriveListing(entries, session.refreshed())
  }

  private suspend fun listFolder(
    session: Session,
    folderId: String,
  ): List<CloudDriveEntry> {
    val dir = if (folderId == ROOT_ID) {
      "/"
    } else {
      fetchMeta(session, folderId, dlink = false).text("path")?.takeIf { it.startsWith("/") } ?: invalid()
    }
    return listByDir(session, dir)
  }

  private suspend fun listByDir(
    session: Session,
    dir: String,
  ): List<CloudDriveEntry> {
    val entries = linkedMapOf<String, CloudDriveEntry>()
    for (page in 1..MAX_PAGES) {
      val response = requestJson(listUrl(dir, page, PAGE_SIZE), session)
      val items = response["list"] as? JsonArray ?: invalid()
      for (item in items) {
        val file = item as? JsonObject ?: invalid()
        val id = file.idText("fs_id")?.takeIf(::isDigits) ?: invalid()
        val name = file.text("server_filename") ?: invalid()
        val isDirectory = when (file.number("isdir") ?: invalid()) {
          0L -> false
          1L -> true
          else -> invalid()
        }
        val size = file.optionalNumber("size")
        val mtimeSeconds = when {
          "server_mtime" in file -> file.optionalNumber("server_mtime")
          "local_mtime" in file -> file.optionalNumber("local_mtime")
          else -> 0L
        }
        if (mtimeSeconds > Long.MAX_VALUE / 1_000L) invalid()
        val modifiedAt = mtimeSeconds * 1_000L
        val entry = CloudDriveEntry(id, name, isDirectory, size, modifiedAt)
        if (entries.put(entry.id, entry) != null) invalid()
      }
      if (items.size < PAGE_SIZE) return entries.values.toList()
    }
    invalid()
  }

  public override suspend fun resolve(
    cookie: String,
    fileId: String,
  ): CloudDriveStream {
    if (!isDigits(fileId)) invalid()
    val session = Session(cookie)
    val meta = try {
      fetchMeta(session, fileId, dlink = true)
    } catch (error: CloudDriveRequestException) {
      Logger.w("Baidu resolve filemetas(dlink=1) failed (${error.message}); retrying metadata without signing")
      fetchMeta(session, fileId, dlink = false)
    }
    val path = meta.text("path")?.takeIf { it.startsWith("/") }
    val rawDlink = meta.text("dlink")
    val candidate = when {
      rawDlink != null -> rawDlink.toHttpUrlOrNull() ?: invalid()
      path != null -> pcsDownloadUrl(path)
      else -> invalid()
    }
    if (!trustedUrlCheck(candidate)) {
      Logger.w("Baidu resolve untrusted candidate host=${candidate.host} scheme=${candidate.scheme} port=${candidate.port}")
      throw CloudDriveRequestException("Untrusted Baidu download destination", false)
    }
    val finalUrl = resolveFinalDownloadUrl(session, candidate)
    return CloudDriveStream(
      url = finalUrl.toString(),
      headers = mapOf(
        "Cookie" to session.cookie(),
        "Referer" to loginUrl,
        "User-Agent" to DOWNLOAD_USER_AGENT,
      ),
      refreshedCookie = session.refreshed(),
    )
  }

  private fun pcsDownloadUrl(path: String): HttpUrl = pcsBaseUrl.newBuilder()
    .addPathSegments("rest/2.0/pcs/file")
    .addQueryParameter("method", "download")
    .addQueryParameter("app_id", APP_ID)
    .addQueryParameter("path", path)
    .build()

  private suspend fun fetchMeta(
    session: Session,
    id: String,
    dlink: Boolean,
  ): JsonObject {
    if (!isDigits(id)) invalid()
    val url = panApi("api/filemetas").newBuilder()
      .addQueryParameter("fsids", "[$id]")
      .addQueryParameter("dlink", if (dlink) "1" else "0")
      .addQueryParameter("web", "1")
      .addQueryParameter("clienttype", "0")
      .addQueryParameter("app_id", APP_ID)
      .build()
    val response = requestJson(url, session)
    val items = (response["info"] as? JsonArray) ?: (response["list"] as? JsonArray) ?: invalid()
    val item = items.singleOrNull() as? JsonObject ?: invalid()
    if (item.idText("fs_id") != id) invalid()
    return item
  }

  private suspend fun resolveFinalDownloadUrl(
    session: Session,
    start: HttpUrl,
  ): HttpUrl {
    var current = start
    repeat(MAX_REDIRECTS + 1) { hop ->
      val request = Request.Builder()
        .url(current)
        .header("Cookie", session.cookie())
        .header("Referer", loginUrl)
        .header("User-Agent", DOWNLOAD_USER_AGENT)
        .header("Range", "bytes=0-0")
        .get()
        .build()
      val next = executeCall(request) { response ->
        if (response.code in REDIRECT_CODES) {
          val location = response.header("Location") ?: invalid()
          val resolved = current.resolve(location) ?: invalid()
          if (!trustedUrlCheck(resolved)) {
            Logger.w("Baidu resolve untrusted redirect host=${resolved.host} scheme=${resolved.scheme} port=${resolved.port}")
            throw CloudDriveRequestException("Untrusted Baidu download destination", false)
          }
          session.merge(response)
          resolved
        } else {
          when {
            response.code == 401 -> throw CloudDriveAuthenticationException()
            response.code == 403 -> throw classifyDownload403(response)
            response.code == 429 -> throw CloudDriveRequestException("Baidu download HTTP error 429", false)
            response.code == 200 || response.code == 206 || response.code == 416 -> {
              session.merge(response)
              null
            }
            else -> throw CloudDriveRequestException(
              "Baidu download HTTP error ${response.code}",
              response.code == 408 || response.code in 500..599,
            )
          }
        }
      }
      if (next == null) return current
      if (hop == MAX_REDIRECTS) throw CloudDriveRequestException("Too many Baidu download redirects", false)
      current = next
    }
    throw CloudDriveRequestException("Too many Baidu download redirects", false)
  }

  private fun classifyDownload403(response: Response): IOException {
    val source = response.body.source()
    if (!source.request(MAX_ERROR_BYTES + 1)) {
      val text = source.readByteArray().decodeToString()
      val json = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull()
      val errno = json?.number("errno")
      if (errno != null) Logger.w("Baidu download 403 errno=$errno")
      if (errno in AUTH_ERRNOS) return CloudDriveAuthenticationException()
      if (errno != null) return CloudDriveRequestException(baiduErrorMessage(errno), false)
    }
    return CloudDriveRequestException("Baidu download access denied", false)
  }

  private fun listUrl(
    dir: String,
    page: Int,
    num: Int,
  ): HttpUrl = panApi("api/list").newBuilder()
    .addQueryParameter("dir", dir)
    .addQueryParameter("order", "name")
    .addQueryParameter("desc", "0")
    .addQueryParameter("page", page.toString())
    .addQueryParameter("num", num.toString())
    .addQueryParameter("web", "1")
    .addQueryParameter("clienttype", "0")
    .addQueryParameter("app_id", APP_ID)
    .build()

  private fun panApi(path: String): HttpUrl = panBaseUrl.resolve(path) ?: invalid()

  private suspend fun requestJson(
    url: HttpUrl,
    session: Session,
  ): JsonObject {
    val request = Request.Builder()
      .url(url)
      .header("Cookie", session.cookie())
      .header("Referer", loginUrl)
      .header("User-Agent", userAgent)
      .header("Accept", "application/json")
      .build()
    return executeCall(request) { response ->
      if (response.code == 401 || response.code == 403) throw CloudDriveAuthenticationException()
      if (!response.isSuccessful) {
        throw CloudDriveRequestException(
          "Baidu HTTP error ${response.code}",
          response.code == 408 || response.code in 500..599,
        )
      }
      val source = response.body.source()
      if (source.request(MAX_RESPONSE_BYTES + 1)) invalid()
      val bytes = source.readByteArray()
      val json = try {
        Json.parseToJsonElement(bytes.decodeToString()) as? JsonObject ?: invalid()
      } catch (_: IllegalArgumentException) {
        invalid()
      }
      validateJson(json)
      session.merge(response)
      json
    }
  }

  private suspend fun <T> executeCall(
    request: Request,
    handle: (Response) -> T,
  ): T = suspendCancellableCoroutine { continuation ->
    val call = client.newCall(request)
    continuation.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
      override fun onFailure(
        call: Call,
        e: IOException,
      ) {
        continuation.resumeWithException(CloudDriveRequestException("Baidu request failed", true))
      }

      override fun onResponse(
        call: Call,
        response: Response,
      ) {
        try {
          val result = response.use(handle)
          continuation.resume(result)
        } catch (error: IOException) {
          continuation.resumeWithException(
            if (error is CloudDriveAuthenticationException || error is CloudDriveRequestException) {
              error
            } else {
              CloudDriveRequestException("Baidu request or response failed", true)
            },
          )
        }
      }
    })
  }

  private fun validateJson(json: JsonObject) {
    val errno = json.number("errno") ?: invalid()
    when (errno) {
      0L -> Unit
      in AUTH_ERRNOS -> {
        Logger.w("Baidu JSON auth error errno=$errno")
        throw CloudDriveAuthenticationException()
      }
      else -> {
        Logger.w("Baidu JSON request error errno=$errno")
        throw CloudDriveRequestException(baiduErrorMessage(errno), false)
      }
    }
  }

  private class Session(original: String) {
    val values = linkedMapOf<String, String>()
    private var changed = false

    init {
      if (original.isBlank() || original.any { it.code < 32 || it.code >= 127 }) throw CloudDriveAuthenticationException()
      original.split(';').filter { it.isNotBlank() }.forEach { part ->
        val pair = part.trim().split('=', limit = 2)
        if (pair.size != 2 || !COOKIE_NAME.matches(pair[0])) throw CloudDriveAuthenticationException()
        values[pair[0]] = pair[1]
      }
      if (values["BDUSS"].isNullOrBlank()) throw CloudDriveAuthenticationException()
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

  internal companion object {
    const val ROOT_ID: String = "root"
    private const val APP_ID = "250528"
    private const val DOWNLOAD_USER_AGENT = "pan.baidu.com"
    private const val PAGE_SIZE = 100
    private const val MAX_PAGES = 10_000
    private const val MAX_REDIRECTS = 5
    private const val MAX_RESPONSE_BYTES = 4L * 1024 * 1024
    private const val MAX_ERROR_BYTES = 64L * 1024
    private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
    private val AUTH_ERRNOS = setOf(-6L, 110L, 31024L)
    private val TRUSTED_DOMAINS = setOf("baidu.com", "baidupcs.com", "bcebos.com")
    private val COOKIE_NAME = Regex("[!#$%&'*+.^_`|~0-9A-Za-z-]+")

    private fun isDigits(value: String): Boolean = value.isNotEmpty() && value.all { it in '0'..'9' }
    private fun baiduErrorMessage(errno: Long): String = "Baidu error $errno"

    fun isTrustedDownloadUrl(url: HttpUrl): Boolean = url.isHttps &&
      url.username.isEmpty() &&
      url.password.isEmpty() &&
      url.port == 443 &&
      TRUSTED_DOMAINS.any { url.host == it || url.host.endsWith(".$it") }

    private fun invalid(): Nothing = throw CloudDriveRequestException("Invalid Baidu response", false)
    private fun JsonObject.text(key: String): String? = (get(key) as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    private fun JsonObject.number(key: String): Long? = (get(key) as? JsonPrimitive)?.longOrNull
    private fun JsonObject.idText(key: String): String? = (get(key) as? JsonPrimitive)
      ?.takeIf { it.isString || it.longOrNull != null }
      ?.contentOrNull
      ?.takeIf { it.isNotBlank() }

    private fun JsonObject.optionalNumber(key: String): Long = if (key in this) {
      (number(key) ?: invalid()).also { if (it < 0) invalid() }
    } else {
      0L
    }
  }
}
