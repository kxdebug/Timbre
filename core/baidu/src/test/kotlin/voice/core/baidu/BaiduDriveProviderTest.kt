package voice.core.baidu

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import voice.core.cloudDrive.CloudDriveAuthenticationException
import voice.core.cloudDrive.CloudDriveRequestException
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BaiduDriveProviderTest {
  private lateinit var server: MockWebServer
  private lateinit var client: OkHttpClient
  private lateinit var provider: BaiduDriveProvider

  @Before
  fun setUp() {
    server = MockWebServer()
    server.start()
    client = OkHttpClient()
    provider = BaiduDriveProvider(
      client = client,
      panBaseUrl = server.url("/"),
      pcsBaseUrl = server.url("/"),
      trustedUrlCheck = { url ->
        (url.host == server.hostName && url.port == server.port) ||
          BaiduDriveProvider.isTrustedDownloadUrl(url)
      },
    )
  }

  @After
  fun tearDown() {
    server.close()
    client.connectionPool.evictAll()
    client.dispatcher.executorService.shutdown()
  }

  @Test
  fun loginRequiresBdussAndVerifiesWithLoginStatusAndProbe() = runBlocking<Unit> {
    assertFailsWith<CloudDriveAuthenticationException> { provider.login("STOKEN=only") }
    assertEquals(0, server.requestCount)

    enqueue("""{"errno":0,"login_info":{"uk":123456789,"username":"百度用户"}}""", "STOKEN=new; Path=/")
    enqueue(listResponse(emptyList()), "PANPSC=extra; Path=/")
    val result = provider.login("BDUSS=secret; STOKEN=old")
    assertEquals("123456789", result.accountId)
    assertEquals("百度用户", result.name)
    assertEquals("BDUSS=secret; STOKEN=new; PANPSC=extra", result.cookie)

    val statusReq = server.takeRequest()
    assertEquals("/api/loginStatus", statusReq.url.encodedPath)
    assertEquals(provider.userAgent, statusReq.headers["User-Agent"])

    val probeReq = server.takeRequest()
    assertEquals("/api/list", probeReq.url.encodedPath)
    assertEquals("/", probeReq.url.queryParameter("dir"))
    assertEquals("1", probeReq.url.queryParameter("page"))
    assertEquals("1", probeReq.url.queryParameter("num"))
    assertEquals("BDUSS=secret; STOKEN=new", probeReq.headers["Cookie"])
  }

  @Test
  fun loginAuthFailuresThrowAuthenticationException() = runBlocking<Unit> {
    for (errno in listOf(-6, 110, 31024)) {
      enqueue("""{"errno":$errno}""")
      assertFailsWith<CloudDriveAuthenticationException> { provider.login("BDUSS=x") }
    }
    enqueue("""{"errno":0,"login_info":{}}""")
    assertFailsWith<CloudDriveAuthenticationException> { provider.login("BDUSS=x") }

    enqueue("""{"errno":0,"login_info":{"uk":42,"username":"Reader"}}""")
    server.enqueue(MockResponse.Builder().code(403).build())
    assertFailsWith<CloudDriveAuthenticationException> { provider.login("BDUSS=x") }
  }

  @Test
  fun listPaginatesMapsSecondsToMillisAndRevalidatesFolderPath() = runBlocking<Unit> {
    enqueue(listResponse((1..100).map { item(it, "/书库/第${it}章.mp3", isDir = 0) }), "STOKEN=updated; Path=/")
    enqueue(listResponse(listOf(item(101, "/书库/子目录", isDir = 1))))
    val rootListing = provider.list("BDUSS=keep; STOKEN=old", BaiduDriveProvider.ROOT_ID)
    assertEquals(101, rootListing.entries.size)
    assertFalse(rootListing.entries.first().isDirectory)
    assertEquals(42L, rootListing.entries.first().size)
    assertEquals(1_700_000_000_000L, rootListing.entries.first().modifiedAt)
    assertTrue(rootListing.entries.last().isDirectory)
    assertEquals("BDUSS=keep; STOKEN=updated", rootListing.refreshedCookie)

    val firstReq = server.takeRequest()
    assertEquals("/api/list", firstReq.url.encodedPath)
    assertEquals("/", firstReq.url.queryParameter("dir"))
    assertEquals("1", firstReq.url.queryParameter("page"))
    assertEquals("100", firstReq.url.queryParameter("num"))
    val secondReq = server.takeRequest()
    assertEquals("2", secondReq.url.queryParameter("page"))
    assertEquals("BDUSS=keep; STOKEN=updated", secondReq.headers["Cookie"])

    enqueue(metaResponse(101, "/书库/子目录"))
    enqueue(listResponse(listOf(item(201, "/书库/子目录/01.mp3", isDir = 0))))
    val childListing = provider.list("BDUSS=keep; STOKEN=updated", "101")
    assertEquals(1, childListing.entries.size)
    val metadataReq = server.takeRequest()
    assertEquals("/api/filemetas", metadataReq.url.encodedPath)
    assertEquals("[101]", metadataReq.url.queryParameter("fsids"))
    assertEquals("0", metadataReq.url.queryParameter("dlink"))
    val childReq = server.takeRequest()
    assertEquals("/api/list", childReq.url.encodedPath)
    assertEquals("/书库/子目录", childReq.url.queryParameter("dir"))
  }

  @Test
  fun listResolvesCurrentFolderPathForEveryListing() = runBlocking<Unit> {
    enqueue(metaResponse(999, "/有声书/小说"))
    enqueue(listResponse(listOf(item(1000, "/有声书/小说/01.mp3", isDir = 0))))
    val cold = provider.list("BDUSS=keep", "999")
    assertEquals("01.mp3", cold.entries.single().name)
    assertEquals("/api/filemetas", server.takeRequest().url.encodedPath)
    assertEquals("/有声书/小说", server.takeRequest().url.queryParameter("dir"))

    enqueue(metaResponse(999, "/有声书/小说新名"))
    enqueue(listResponse(listOf(item(1000, "/有声书/小说新名/01.mp3", isDir = 0))))
    val refreshed = provider.list("BDUSS=keep", "999")
    assertEquals("01.mp3", refreshed.entries.single().name)
    assertEquals("/api/filemetas", server.takeRequest().url.encodedPath)
    assertEquals("/有声书/小说新名", server.takeRequest().url.queryParameter("dir"))
  }

  @Test
  fun metadataForAnotherIdentityCannotAuthorizeListingOrDownload() = runBlocking<Unit> {
    repeat(3) { enqueue(metaResponse(999, "/replacement.mp3")) }

    assertFalse(assertFailsWith<CloudDriveRequestException> { provider.list("BDUSS=keep", "100") }.retryable)
    assertFalse(assertFailsWith<CloudDriveRequestException> { provider.resolve("BDUSS=keep", "100") }.retryable)
    assertEquals(3, server.requestCount)
  }

  @Test
  fun listRejectsDuplicatesInvalidPayloadsAndNeverLeaksSecrets() = runBlocking<Unit> {
    val invalidBodies = listOf(
      "<html>secret-body</html>",
      """{"errno":2,"errmsg":"secret-body"}""",
      """{"errno":0}""",
      """{"errno":0,"list":[{"fs_id":1,"server_filename":"a","isdir":2}]}""",
      """{"errno":0,"list":[{"fs_id":1,"server_filename":"a","isdir":0,"size":-1}]}""",
      """{"errno":0,"list":[{"fs_id":1,"server_filename":"a","isdir":0},{"fs_id":1,"server_filename":"b","isdir":0}]}""",
    )
    for (body in invalidBodies) {
      enqueue(body)
      val error = assertFailsWith<CloudDriveRequestException> { provider.list("BDUSS=secret-cookie", BaiduDriveProvider.ROOT_ID) }
      assertFalse(error.retryable)
      assertFalse(error.toString().contains("secret"))
      assertFalse(error.cause?.toString().orEmpty().contains("secret"))
    }
    for (badId in listOf("not-numeric", "-1", "+1", "")) {
      assertFailsWith<CloudDriveRequestException> { provider.list("BDUSS=secret", badId) }
    }
  }

  @Test
  fun resolveFollows302RedirectAndSuppliesBaiduDownloadHeaders() = runBlocking<Unit> {
    val dlink = server.url("/file/first?sign=secret").toString()
    val finalUrl = server.url("/cdn/final.mp3?token=final").toString()
    enqueue(metaResponse(555, "/书库/01.mp3", dlink = dlink))
    server.enqueue(
      MockResponse.Builder()
        .code(302)
        .addHeader("Location", finalUrl)
        .addHeader("Set-Cookie", "PANPSC=cdn; Path=/")
        .build(),
    )
    server.enqueue(
      MockResponse.Builder()
        .code(206)
        .addHeader("Content-Range", "bytes 0-0/1024")
        .body("x")
        .build(),
    )

    val stream = provider.resolve("BDUSS=keep", "555")
    assertEquals(finalUrl, stream.url)
    assertEquals("pan.baidu.com", stream.headers["User-Agent"])
    assertEquals("https://pan.baidu.com/", stream.headers["Referer"])
    assertEquals("BDUSS=keep; PANPSC=cdn", stream.headers["Cookie"])
    assertEquals("BDUSS=keep; PANPSC=cdn", stream.refreshedCookie)

    val metaReq = server.takeRequest()
    assertEquals("/api/filemetas", metaReq.url.encodedPath)
    assertEquals("[555]", metaReq.url.queryParameter("fsids"))
    assertEquals("1", metaReq.url.queryParameter("dlink"))

    val hop1 = server.takeRequest()
    assertEquals("/file/first", hop1.url.encodedPath)
    assertEquals("pan.baidu.com", hop1.headers["User-Agent"])
    assertEquals("bytes=0-0", hop1.headers["Range"])

    val hop2 = server.takeRequest()
    assertEquals("/cdn/final.mp3", hop2.url.encodedPath)
    assertEquals("BDUSS=keep; PANPSC=cdn", hop2.headers["Cookie"])
  }

  @Test
  fun resolveFallsBackToPcsDownloadWhenDlinkAbsentAndSupportsEmpty416() = runBlocking<Unit> {
    enqueue(metaResponse(777, "/书库/empty.mp3", dlink = null))
    server.enqueue(MockResponse.Builder().code(416).build())

    val stream = provider.resolve("BDUSS=keep", "777")
    assertTrue(stream.url.contains("/rest/2.0/pcs/file"))
    assertTrue(stream.url.contains("method=download"))
    assertTrue(stream.url.contains("app_id=250528"))
    assertNull(stream.refreshedCookie)

    enqueue(listResponse(listOf(item(888, "/书库/cached.mp3", isDir = 0))))
    val _ = provider.list("BDUSS=keep", BaiduDriveProvider.ROOT_ID)
    enqueue("""{"errno":9019}""")
    enqueue(metaResponse(888, "/书库/renamed.mp3"))
    server.enqueue(MockResponse.Builder().code(206).body("x").build())
    val fallbackStream = provider.resolve("BDUSS=keep", "888")
    assertTrue(fallbackStream.url.contains("/rest/2.0/pcs/file"))
    assertTrue(fallbackStream.url.contains("method=download"))
    assertEquals("/书库/renamed.mp3", fallbackStream.url.toHttpUrl().queryParameter("path"))

    // Signing errors can recover through fresh metadata even without a prior listing.
    enqueue("""{"errno":31362}""")
    enqueue(metaResponse(889, "/书库/cold.mp3", dlink = null))
    server.enqueue(MockResponse.Builder().code(206).body("x").build())
    val coldFallback = provider.resolve("BDUSS=keep", "889")
    assertTrue(coldFallback.url.contains("/rest/2.0/pcs/file"))
    assertTrue(coldFallback.url.contains("method=download"))
  }

  @Test
  fun resolveRejectsTooManyRedirectsAndClassifiesProbeFailures() = runBlocking<Unit> {
    val dlink = server.url("/loop").toString()
    enqueue(metaResponse(10, "/a.mp3", dlink = dlink))
    repeat(6) {
      server.enqueue(MockResponse.Builder().code(302).addHeader("Location", dlink).build())
    }
    assertFalse(assertFailsWith<CloudDriveRequestException> { provider.resolve("BDUSS=x", "10") }.retryable)

    enqueue(metaResponse(10, "/a.mp3", dlink = dlink))
    server.enqueue(MockResponse.Builder().code(403).body("""{"errno":-6}""").build())
    assertFailsWith<CloudDriveAuthenticationException> { provider.resolve("BDUSS=x", "10") }

    enqueue(metaResponse(10, "/a.mp3", dlink = dlink))
    server.enqueue(MockResponse.Builder().code(403).body("""{"errno":31326}""").build())
    assertFalse(assertFailsWith<CloudDriveRequestException> { provider.resolve("BDUSS=x", "10") }.retryable)

    enqueue(metaResponse(10, "/a.mp3", dlink = dlink))
    server.enqueue(MockResponse.Builder().code(503).build())
    assertTrue(assertFailsWith<CloudDriveRequestException> { provider.resolve("BDUSS=x", "10") }.retryable)

    enqueue(metaResponse(10, "/a.mp3", dlink = dlink))
    server.enqueue(MockResponse.Builder().code(429).build())
    assertFalse(assertFailsWith<CloudDriveRequestException> { provider.resolve("BDUSS=x", "10") }.retryable)
  }

  @Test
  fun downloadTrustUsesHttpsAndBaiduDomainBoundaries() = runBlocking<Unit> {
    val strictProvider = BaiduDriveProvider(client, server.url("/"), server.url("/"))
    for (url in listOf(
      "https://d.pcs.baidu.com/file/a",
      "https://qdall01.baidupcs.com/file/a",
      "https://cdn.bcebos.com/file/a",
      "https://baidu.com/file/a",
    )) {
      assertTrue(BaiduDriveProvider.isTrustedDownloadUrl(url.toHttpUrl()), url)
    }
    val untrusted = listOf(
      "http://d.pcs.baidu.com/a",
      "https://baidu.com.evil.test/a",
      "https://evilbaidu.com/a",
      "https://evilbaidupcs.com/a",
      "https://user@d.pcs.baidu.com/a",
      "https://d.pcs.baidu.com:8443/a",
      "https://127.0.0.1/a",
    )
    for (url in untrusted) {
      assertFalse(BaiduDriveProvider.isTrustedDownloadUrl(url.toHttpUrl()), url)
      enqueue(metaResponse(1, "/a.mp3", dlink = url))
      assertFalse(assertFailsWith<CloudDriveRequestException> { strictProvider.resolve("BDUSS=x", "1") }.retryable)
    }

    // Also verify untrusted 302 Location target is rejected before following.
    enqueue(metaResponse(1, "/a.mp3", dlink = server.url("/hop").toString()))
    server.enqueue(MockResponse.Builder().code(302).addHeader("Location", "https://evilbaidu.com/leak").build())
    assertFalse(assertFailsWith<CloudDriveRequestException> { provider.resolve("BDUSS=x", "1") }.retryable)
    assertEquals(untrusted.size + 2, server.requestCount)
  }

  @Test
  fun redirectsOnApiCallsAreNotFollowedAndCancellationCancelsCall() = runBlocking<Unit> {
    server.enqueue(MockResponse.Builder().code(302).addHeader("Location", server.url("/leak").toString()).build())
    assertFailsWith<IOException> { provider.list("BDUSS=secret", BaiduDriveProvider.ROOT_ID) }
    assertEquals(1, server.requestCount)

    val task = async(Dispatchers.Default) { provider.list("BDUSS=x", BaiduDriveProvider.ROOT_ID) }
    withContext(Dispatchers.IO) { assertNotNull(server.takeRequest(5, TimeUnit.SECONDS)) }
    val call = client.dispatcher.runningCalls().single()
    task.cancelAndJoin()
    assertTrue(task.isCancelled)
    assertTrue(call.isCanceled())
  }

  private fun enqueue(
    body: String,
    cookie: String? = null,
  ) {
    server.enqueue(
      MockResponse.Builder().body(body).apply {
        if (cookie != null) addHeader("Set-Cookie", cookie)
      }.build(),
    )
  }

  private fun item(
    id: Int,
    path: String,
    isDir: Int,
  ): String {
    val name = path.substringAfterLast('/')
    return """{"fs_id":$id,"path":"$path","server_filename":"$name","isdir":$isDir,"size":42,"server_mtime":1700000000}"""
  }

  private fun listResponse(items: List<String>): String = """{"errno":0,"list":[${items.joinToString(",")}]}"""

  private fun metaResponse(
    id: Long,
    path: String,
    dlink: String? = null,
  ): String {
    val dlinkPart = if (dlink != null) ""","dlink":"$dlink"""" else ""
    return """{"errno":0,"list":[{"fs_id":$id,"path":"$path","server_filename":"${path.substringAfterLast('/')}","isdir":0$dlinkPart}]}"""
  }
}
