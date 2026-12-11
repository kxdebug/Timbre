package voice.core.quark

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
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

class QuarkDriveProviderTest {
  private lateinit var server: MockWebServer
  private lateinit var provider: QuarkDriveProvider
  private lateinit var client: OkHttpClient

  @Before
  fun setUp() {
    server = MockWebServer()
    server.start()
    client = OkHttpClient()
    provider = QuarkDriveProvider(client, server.url("/1/clouddrive/"), server.url("/account/info"))
  }

  @After
  fun tearDown() {
    server.close()
    client.connectionPool.evictAll()
    client.dispatcher.executorService.shutdown()
  }

  @Test
  fun resolutionClassifiesTransientHttpAndInvalidResponseFailures() = runBlocking<Unit> {
    for (code in listOf(408, 429, 500, 503, 400, 404, 302)) {
      server.enqueue(MockResponse.Builder().code(code).build())
      val error = assertFailsWith<CloudDriveRequestException> { provider.resolve("sid=secret", "file") }
      assertEquals(code == 408 || code >= 500, error.retryable)
      assertFalse(error.toString().contains("secret"))
    }
    enqueue("invalid secret body")
    assertFalse(assertFailsWith<CloudDriveRequestException> { provider.resolve("sid=secret", "file") }.retryable)
    enqueue(download("https://evil.test/audio"))
    assertFalse(assertFailsWith<CloudDriveRequestException> { provider.resolve("sid=secret", "file") }.retryable)
  }

  @Test
  fun loginUsesVerifiedIdentityAndChecksRootWithRefreshedCookie() = runBlocking<Unit> {
    enqueue("""{"success":true,"code":"OK","data":{"uid":"server-id","nickname":"昵称"}}""", "__puus=new; Path=/")
    enqueue(page(emptyList(), 0), "session=extra; Path=/")
    val result = provider.login("__uid=cookie-id; __puus=old")
    assertEquals("server-id", result.accountId)
    assertEquals("昵称", result.name)
    assertEquals("__uid=cookie-id; __puus=new; session=extra", result.cookie)
    val account = server.takeRequest()
    assertEquals("/account/info", account.url.encodedPath)
    assertEquals("pc", account.url.queryParameter("platform"))
    assertEquals(provider.userAgent, account.headers["User-Agent"])
    assertFalse(provider.userAgent.contains("Mobile"))
    val root = server.takeRequest()
    assertEquals("0", root.url.queryParameter("pdir_fid"))
    assertEquals("__uid=cookie-id; __puus=new", root.headers["Cookie"])
  }

  @Test
  fun loginFallsBackOnlyToVerifiedUidCookie() = runBlocking<Unit> {
    enqueue("""{"data":{"nickname":"Reader"}}""")
    enqueue(page(emptyList(), 0))
    assertEquals("stable", provider.login("__uid=stable").accountId)
    enqueue("""{"data":{"nickname":"Reader"}}""")
    assertFailsWith<CloudDriveAuthenticationException> { provider.login("session=secret") }
    enqueue("""{"data":null}""")
    assertFailsWith<CloudDriveAuthenticationException> { provider.login("__uid=stable") }
    assertEquals(4, server.requestCount)
  }

  @Test
  fun accountOkWithoutIdentityRequiresLogin() = runBlocking<Unit> {
    enqueue("""{"success":true,"data":{},"code":"OK"}""")
    assertFailsWith<CloudDriveAuthenticationException> { provider.login("sid=x") }
    assertEquals(1, server.requestCount)
  }

  @Test
  fun loginFailsWhenRootPermissionIsDenied() = runBlocking<Unit> {
    enqueue("""{"data":{"uid":"id","nickname":"Reader"}}""")
    server.enqueue(MockResponse.Builder().code(403).build())
    assertFailsWith<CloudDriveAuthenticationException> { provider.login("sid=secret") }
  }

  @Test
  fun listsAllPagesAndPropagatesCookieAcrossPages() = runBlocking<Unit> {
    enqueue(page((1..100).map(::entry), 101), "__puus=updated; Path=/")
    enqueue(page(listOf(entry(101, file = false)), 101))
    val result = provider.list("__puus=old; sid=keep", "folder")
    assertEquals(101, result.entries.size)
    assertTrue(result.entries.last().isDirectory)
    assertEquals(42L, result.entries.first().size)
    assertEquals(1234L, result.entries.first().modifiedAt)
    assertEquals("__puus=updated; sid=keep", result.refreshedCookie)
    val first = server.takeRequest()
    assertEquals("/1/clouddrive/file/sort", first.url.encodedPath)
    mapOf(
      "pr" to "ucpro", "fr" to "pc", "pdir_fid" to "folder", "_page" to "1", "_size" to "100",
      "_fetch_total" to "1", "fetch_all_file" to "1", "fetch_risk_file_name" to "1",
      "_sort" to "file_type:asc,file_name:asc",
    ).forEach { (key, value) ->
      assertEquals(value, first.url.queryParameter(key))
    }
    val second = server.takeRequest()
    assertEquals("2", second.url.queryParameter("_page"))
    assertEquals("__puus=updated; sid=keep", second.headers["Cookie"])
  }

  @Test
  fun duplicateOrIncompleteOrChangingPagesFailInsteadOfReturningPartialResults() = runBlocking<Unit> {
    enqueue(page(listOf(entry(1)), 2))
    enqueue(page(listOf(entry(1)), 2))
    assertFailsWith<IOException> { provider.list("sid=x", "0") }
    enqueue(page(listOf(entry(1)), 2))
    enqueue(page(emptyList(), 2))
    assertFailsWith<IOException> { provider.list("sid=x", "0") }
    enqueue(page(listOf(entry(1)), 2))
    enqueue(page(listOf(entry(2)), 3))
    assertFailsWith<IOException> { provider.list("sid=x", "0") }
    enqueue(page(listOf(entry(1)), 2))
    server.enqueue(MockResponse.Builder().code(500).build())
    assertFailsWith<IOException> { provider.list("sid=x", "0") }
    assertEquals(8, server.requestCount)
  }

  @Test
  fun malformedEnvelopesAndBusinessFailuresAreRejectedWithoutSensitiveErrors() = runBlocking<Unit> {
    val bodies = listOf(
      "<html>secret-body</html>",
      """{"status":200,"code":99,"message":"secret-body"}""",
      """{"status":500,"code":0,"message":"secret-body"}""",
      """{"status":"broken","code":0}""",
      """{"status":200,"code":0,"data":{"list":[]}}""",
      """{"status":200,"code":0,"data":{"list":[{"fid":"x"}]},"metadata":{"_total":1}}""",
      page(emptyList(), 1_000_001),
    )
    for (body in bodies) {
      enqueue(body)
      val error = assertFailsWith<IOException> { provider.list("sid=secret-cookie", "secret-folder") }
      assertFalse(error.toString().contains("secret"))
      // Coroutine stack recovery may add a sanitized copy as the cause.
      assertFalse(error.cause?.toString().orEmpty().contains("secret"))
    }
    assertEquals(bodies.size, server.requestCount)
  }

  @Test
  fun httpAndJsonAuthenticationErrorsAreTypedAndRateLimitsAreNotRetried() = runBlocking<Unit> {
    for (code in listOf(401, 403)) {
      server.enqueue(MockResponse.Builder().code(code).build())
      assertFailsWith<CloudDriveAuthenticationException> { provider.list("sid=x", "0") }
      enqueue("""{"status":$code,"code":1}""")
      assertFailsWith<CloudDriveAuthenticationException> { provider.list("sid=x", "0") }
    }
    server.enqueue(MockResponse.Builder().code(429).addHeader("Retry-After", "0").build())
    assertFailsWith<IOException> { provider.list("sid=x", "0") }
    enqueue("""{"status":429,"code":429}""")
    assertFailsWith<IOException> { provider.list("sid=x", "0") }
    assertEquals(6, server.requestCount)
  }

  @Test
  fun downloadUsesJsonAndReturnsRequiredHeadersAndMergedCookie() = runBlocking<Unit> {
    enqueue(download("https://download.uc.cn/audio.mp3?token=sensitive"), "__puus=new; Path=/")
    val stream = provider.resolve("sid=keep; __puus=old", "file-id")
    assertEquals("https://download.uc.cn/audio.mp3?token=sensitive", stream.url)
    assertEquals("sid=keep; __puus=new", stream.headers["Cookie"])
    assertEquals("https://pan.quark.cn/", stream.headers["Referer"])
    assertEquals(provider.userAgent, stream.headers["User-Agent"])
    assertEquals("sid=keep; __puus=new", stream.refreshedCookie)
    val request = server.takeRequest()
    assertEquals("POST", request.method)
    assertEquals("""{"fids":["file-id"]}""", request.body?.utf8())
    assertEquals("ucpro", request.url.queryParameter("pr"))
  }

  @Test
  fun downloadTrustUsesHttpsAndDomainBoundaries() = runBlocking<Unit> {
    for (url in listOf("https://quark.cn/a", "https://dl.quark.cn/a", "https://uc.cn/a")) {
      enqueue(download(url))
      assertNotNull(provider.resolve("sid=x", "file").headers["Cookie"])
    }
    for (url in listOf(
      "http://dl.quark.cn/a", "https://quark.cn.evil.test/a", "https://evilquark.cn/a",
      "https://evil.test/a", "https://quark.cn@evil.test/a", "https://user@quark.cn/a",
      "https://dl.uc.cn:8443/a", "file:///audio.mp3", "https://127.0.0.1/a",
    )) {
      enqueue(download(url))
      assertFailsWith<IOException> { provider.resolve("sid=x", "file") }
    }
  }

  @Test
  fun redirectsAreNotFollowedAndExpiredCookiesAreRemoved() = runBlocking<Unit> {
    server.enqueue(MockResponse.Builder().code(302).addHeader("Location", server.url("/leak").toString()).build())
    assertFailsWith<IOException> { provider.list("sid=secret", "0") }
    assertEquals(1, server.requestCount)
    enqueue(page(emptyList(), 0), "old=gone; Max-Age=0; Path=/")
    assertEquals("sid=keep", provider.list("old=value; sid=keep", "0").refreshedCookie)
    enqueue(page(emptyList(), 0))
    assertNull(provider.list("sid=keep", "0").refreshedCookie)
  }

  @Test
  fun cancellationCancelsTheUnderlyingCall() = runBlocking<Unit> {
    // No response is queued: the request remains in flight until cancelled.
    val task = async(Dispatchers.Default) { provider.list("sid=x", "0") }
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

  private fun entry(
    id: Int,
    file: Boolean = true,
  ): String = """{"fid":"$id","file_name":"Chapter $id","file":$file,"size":42,"updated_at":1234}"""

  private fun page(
    entries: List<String>,
    total: Int,
  ): String = """{"status":200,"code":0,"data":{"list":[${entries.joinToString(",")}]},"metadata":{"_total":$total}}"""

  private fun download(url: String): String = """{"status":200,"code":0,"data":[{"download_url":"$url"}]}"""
}
