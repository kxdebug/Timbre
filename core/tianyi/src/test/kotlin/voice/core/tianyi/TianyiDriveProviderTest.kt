package voice.core.tianyi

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
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TianyiDriveProviderTest {
  private lateinit var server: MockWebServer
  private lateinit var client: OkHttpClient
  private lateinit var provider: TianyiDriveProvider

  @Before
  fun setUp() {
    server = MockWebServer()
    server.start()
    client = OkHttpClient()
    provider = TianyiDriveProvider(
      client = client,
      baseUrl = server.url("/"),
      trustedUrlCheck = { url ->
        (url.host == server.hostName && url.port == server.port) ||
          TianyiDriveProvider.isTrustedDownloadUrl(url)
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
  fun loginVerifiesUserInfoAndProbesRootFolder() = runBlocking<Unit> {
    assertFailsWith<CloudDriveAuthenticationException> { provider.login("   ") }
    assertEquals(0, server.requestCount)

    enqueue("""{"res_code":0,"userId":987654321,"nickName":"天翼用户","loginName":"13800138000@189.cn"}""", "JSESSIONID=new; Path=/")
    enqueue(listResponse(folders = emptyList(), files = emptyList(), count = 0), "ECID=extra; Path=/")
    val result = provider.login("COOKIE_LOGIN_USER=secret; JSESSIONID=old")
    assertEquals("987654321", result.accountId)
    assertEquals("天翼用户", result.name)
    assertEquals("COOKIE_LOGIN_USER=secret; JSESSIONID=new; ECID=extra", result.cookie)

    val userReq = server.takeRequest()
    assertEquals("/api/open/user/getUserInfoForPortal.action", userReq.url.encodedPath)
    assertEquals("application/json;charset=UTF-8", userReq.headers["Accept"])
    assertEquals(provider.userAgent, userReq.headers["User-Agent"])

    val probeReq = server.takeRequest()
    assertEquals("/api/open/file/listFiles.action", probeReq.url.encodedPath)
    assertEquals(TianyiDriveProvider.PERSONAL_ROOT_ID, probeReq.url.queryParameter("folderId"))
    assertEquals("1", probeReq.url.queryParameter("pageNum"))
    assertEquals("1", probeReq.url.queryParameter("pageSize"))
    assertEquals("COOKIE_LOGIN_USER=secret; JSESSIONID=new", probeReq.headers["Cookie"])
  }

  @Test
  fun loginClassifiesHttp400InvalidSessionKeyAsAuthenticationException() = runBlocking<Unit> {
    server.enqueue(
      MockResponse.Builder()
        .code(400)
        .body("""{"errorCode":"InvalidSessionKey","errorMsg":"cookieUserSession is null or invalid"}""")
        .build(),
    )
    assertFailsWith<CloudDriveAuthenticationException> { provider.login("COOKIE_LOGIN_USER=expired") }

    enqueue("""{"res_code":-1,"res_message":"not login"}""")
    assertFailsWith<CloudDriveAuthenticationException> { provider.login("COOKIE_LOGIN_USER=expired") }

    enqueue("""{"res_code":0,"userId":123,"nickName":"User"}""")
    server.enqueue(
      MockResponse.Builder()
        .code(400)
        .body("""{"errorCode":"InvalidSessionKey","errorMsg":"expired"}""")
        .build(),
    )
    assertFailsWith<CloudDriveAuthenticationException> { provider.login("COOKIE_LOGIN_USER=expired") }
  }

  @Test
  fun rootListsPersonalAndFamilySpacesAndBrowsesAndResolvesBoth() = runBlocking<Unit> {
    enqueue("""{"sessionKey":"sk-123"}""")
    enqueue("""{"accessToken":"tok-abc","expiresIn":3600}""")
    enqueue("""{"res_code":0,"familyInfoResp":[{"familyId":7788,"remarkName":"我的家"}]}""")
    val spaces = provider.list("COOKIE_LOGIN_USER=keep", TianyiDriveProvider.ROOT_ID)
    assertEquals(2, spaces.entries.size)
    assertEquals(TianyiDriveProvider.PERSONAL_ROOT_ID, spaces.entries[0].id)
    assertEquals("个人文件", spaces.entries[0].name)
    assertEquals("family:7788", spaces.entries[1].id)
    assertEquals("家庭共享（我的家）", spaces.entries[1].name)

    val briefReq = server.takeRequest()
    assertEquals("/api/portal/v2/getUserBriefInfo.action", briefReq.url.encodedPath)
    assertEquals("COOKIE_LOGIN_USER=keep", briefReq.headers["Cookie"])

    val tokenReq = server.takeRequest()
    assertEquals("/api/open/oauth2/getAccessTokenBySsKey.action", tokenReq.url.encodedPath)
    assertEquals("sk-123", tokenReq.url.queryParameter("sessionKey"))
    assertEquals("1", tokenReq.headers["Sign-Type"])
    assertEquals("600100422", tokenReq.headers["AppKey"])
    assertEquals(
      md5("AppKey=600100422&Timestamp=${tokenReq.headers["Timestamp"]}"),
      tokenReq.headers["Signature"],
    )

    val familyListReq = server.takeRequest()
    assertEquals("/open/family/manage/getFamilyList.action", familyListReq.url.encodedPath)
    assertNull(familyListReq.headers["Cookie"])
    assertEquals("1", familyListReq.headers["Sign-Type"])
    assertEquals("tok-abc", familyListReq.headers["Accesstoken"])
    assertEquals(
      md5("AccessToken=tok-abc&Timestamp=${familyListReq.headers["Timestamp"]}"),
      familyListReq.headers["Signature"],
    )

    // Family listing uses cached accessToken, empty root folderId, and signs all query params.
    enqueue(
      listResponse(
        folders = listOf(folder(111, "有声书", "2024-01-02 03:04:05")),
        files = listOf(file(222, "01.mp3", 4096L, "2024-01-02 03:04:05")),
        count = 2,
      ),
    )
    val familyEntries = provider.list("COOKIE_LOGIN_USER=keep", "family:7788").entries
    assertEquals(listOf("family:7788:111", "family:7788:222"), familyEntries.map { it.id })
    val familyReq = server.takeRequest()
    assertEquals("/open/family/file/listFiles.action", familyReq.url.encodedPath)
    assertEquals("7788", familyReq.url.queryParameter("familyId"))
    assertEquals("", familyReq.url.queryParameter("folderId"))
    assertEquals("3", familyReq.url.queryParameter("orderBy"))
    assertEquals("tok-abc", familyReq.headers["Accesstoken"])
    val expectedSignParams = sortedMapOf(
      "AccessToken" to "tok-abc",
      "Timestamp" to familyReq.headers["Timestamp"]!!,
      "descending" to "false",
      "familyId" to "7788",
      "folderId" to "",
      "iconOption" to "5",
      "mediaType" to "0",
      "orderBy" to "3",
      "pageNum" to "1",
      "pageSize" to "100",
    ).entries.map { "${it.key}=${it.value}" }.sorted().joinToString("&")
    assertEquals(md5(expectedSignParams), familyReq.headers["Signature"])

    // InvalidAccessToken evicts cached token and retries once with a refreshed token.
    server.enqueue(
      MockResponse.Builder()
        .code(400)
        .body("""{"errorCode":"InvalidAccessToken","errorMsg":"expired"}""")
        .build(),
    )
    enqueue("""{"sessionKey":"sk-456"}""")
    enqueue("""{"accessToken":"tok-new","expiresIn":3600}""")
    enqueue(listResponse(folders = emptyList(), files = listOf(file(333, "02.mp3", 2048L, "2024-01-02 03:04:05")), count = 1))
    val subEntries = provider.list("COOKIE_LOGIN_USER=keep", "family:7788:111").entries
    assertEquals(listOf("family:7788:333"), subEntries.map { it.id })
    assertEquals("/open/family/file/listFiles.action", server.takeRequest().url.encodedPath)
    assertEquals("/api/portal/v2/getUserBriefInfo.action", server.takeRequest().url.encodedPath)
    assertEquals("/api/open/oauth2/getAccessTokenBySsKey.action", server.takeRequest().url.encodedPath)
    val retriedReq = server.takeRequest()
    assertEquals("111", retriedReq.url.queryParameter("folderId"))
    assertEquals("tok-new", retriedReq.headers["Accesstoken"])

    // Family file download uses family download endpoint with refreshed accessToken.
    val cdnUrl = server.url("/cdn/family.mp3").toString()
    enqueue("""{"res_code":0,"fileDownloadUrl":"$cdnUrl"}""")
    server.enqueue(MockResponse.Builder().code(206).body("x").build())
    val stream = provider.resolve("COOKIE_LOGIN_USER=keep", "family:7788:222")
    assertEquals(cdnUrl, stream.url)
    val dlReq = server.takeRequest()
    assertEquals("/open/family/file/getFileDownloadUrl.action", dlReq.url.encodedPath)
    assertEquals("7788", dlReq.url.queryParameter("familyId"))
    assertEquals("222", dlReq.url.queryParameter("fileId"))
    assertEquals("tok-new", dlReq.headers["Accesstoken"])
  }

  @Test
  fun rootAcceptsASuccessfulEmptyFamilyList() = runBlocking<Unit> {
    enqueue("""{"sessionKey":"validation-session"}""")
    enqueue("""{"accessToken":"validation-token","expiresIn":3600}""")
    enqueue("""{"res_code":0,"familyInfoResp":[]}""")

    val listing = provider.list("COOKIE_LOGIN_USER=keep", TianyiDriveProvider.ROOT_ID)

    assertEquals(listOf(TianyiDriveProvider.PERSONAL_ROOT_ID), listing.entries.map { it.id })
  }

  @Test
  fun listAcceptsMissingOrNullOptionalArrays() = runBlocking<Unit> {
    for (fileListAo in listOf("{}", """{"folderList":null,"fileList":null}""")) {
      enqueue("""{"res_code":0,"fileListAO":$fileListAo}""")
      assertTrue(provider.list("COOKIE_LOGIN_USER=keep", TianyiDriveProvider.PERSONAL_ROOT_ID).entries.isEmpty())
    }
  }

  @Test
  fun listPaginatesMapsFoldersFilesAndParsesChinaTimestamps() = runBlocking<Unit> {
    val page1Files = (1..99).map { file(it, "第${it}集.mp3", size = 1024L, lastOpTime = "2024-01-02 03:04:05") }
    enqueue(
      listResponse(folders = listOf(folder(100, "子文件夹", "2024-01-02 03:04:05")), files = page1Files, count = 101),
      "COOKIE_LOGIN_USER=rotated; Path=/",
    )
    enqueue(
      listResponse(
        folders = emptyList(),
        files = listOf(file(101, "第101集.mp3", size = 2048L, lastOpTime = "2024-01-02 03:04:05")),
        count = 101,
      ),
    )

    val listing = provider.list("COOKIE_LOGIN_USER=keep", TianyiDriveProvider.PERSONAL_ROOT_ID)
    assertEquals(101, listing.entries.size)
    assertTrue(listing.entries.first().isDirectory)
    assertEquals("100", listing.entries.first().id)
    assertEquals(0L, listing.entries.first().size)
    assertEquals(1704135845000L, listing.entries.first().modifiedAt)
    assertFalse(listing.entries[1].isDirectory)
    assertEquals(1024L, listing.entries[1].size)
    assertEquals("COOKIE_LOGIN_USER=rotated", listing.refreshedCookie)

    val firstReq = server.takeRequest()
    assertEquals("/api/open/file/listFiles.action", firstReq.url.encodedPath)
    assertEquals("-11", firstReq.url.queryParameter("folderId"))
    assertEquals("1", firstReq.url.queryParameter("pageNum"))
    assertEquals("100", firstReq.url.queryParameter("pageSize"))
    val secondReq = server.takeRequest()
    assertEquals("2", secondReq.url.queryParameter("pageNum"))
    assertEquals("COOKIE_LOGIN_USER=rotated", secondReq.headers["Cookie"])
  }

  @Test
  fun listRejectsBadFolderIdsDuplicatesAndInvalidPayloadsWithoutLeakingSecrets() = runBlocking<Unit> {
    for (badId in listOf("", "0/..", "family:", "family:123:", "a?b=1")) {
      assertFailsWith<CloudDriveRequestException> { provider.list("COOKIE_LOGIN_USER=secret", badId) }
    }
    val invalidBodies = listOf(
      "<html>secret-body</html>",
      """{"res_code":0}""",
      """{"errorCode":"InternalError","errorMsg":"secret-body"}""",
      """{"res_code":0,"fileListAO":{"count":2,"folderList":[{"id":"1","name":"A"}],"fileList":[{"id":"1","name":"B","size":10}]}}""",
      """{"res_code":0,"fileListAO":{"count":1,"folderList":[],"fileList":[{"id":"1","name":"B","size":-5}]}}""",
    )
    for (body in invalidBodies) {
      enqueue(body)
      val error =
        assertFailsWith<CloudDriveRequestException> {
          provider.list("COOKIE_LOGIN_USER=secret-cookie", TianyiDriveProvider.PERSONAL_ROOT_ID)
        }
      assertFalse(error.retryable)
      assertFalse(error.toString().contains("secret"))
      assertFalse(error.cause?.toString().orEmpty().contains("secret"))
    }

    // Null size is safely treated as 0 instead of failing.
    enqueue("""{"res_code":0,"fileListAO":{"count":0,"folderList":[{"id":"10","name":"Dir","size":null}],"fileList":[]}}""")
    assertEquals(0L, provider.list("COOKIE_LOGIN_USER=keep", TianyiDriveProvider.PERSONAL_ROOT_ID).entries.single().size)
  }

  @Test
  fun resolveFollows302RedirectAndSuppliesHeaders() = runBlocking<Unit> {
    val downloadUrl = server.url("/download/token123").toString()
    val cdnUrl = server.url("/cdn/audio.mp3?Expires=999").toString()
    enqueue("""{"res_code":0,"res_message":"成功","fileDownloadUrl":"$downloadUrl"}""")
    server.enqueue(
      MockResponse.Builder()
        .code(302)
        .addHeader("Location", cdnUrl)
        .addHeader("Set-Cookie", "CDN=abc; Path=/")
        .build(),
    )
    server.enqueue(MockResponse.Builder().code(206).body("x").build())

    val stream = provider.resolve("COOKIE_LOGIN_USER=keep", "555666")
    assertEquals(cdnUrl, stream.url)
    assertEquals("COOKIE_LOGIN_USER=keep; CDN=abc", stream.headers["Cookie"])
    assertEquals("https://cloud.189.cn/", stream.headers["Referer"])
    assertEquals(provider.userAgent, stream.headers["User-Agent"])
    assertEquals("COOKIE_LOGIN_USER=keep; CDN=abc", stream.refreshedCookie)

    val metaReq = server.takeRequest()
    assertEquals("/api/open/file/getFileDownloadUrl.action", metaReq.url.encodedPath)
    assertEquals("555666", metaReq.url.queryParameter("fileId"))
    val hop1 = server.takeRequest()
    assertEquals("bytes=0-0", hop1.headers["Range"])
    val hop2 = server.takeRequest()
    assertEquals("/cdn/audio.mp3", hop2.url.encodedPath)
  }

  @Test
  fun resolveClassifiesFailuresAndRejectsUntrustedDownloadDomains() = runBlocking<Unit> {
    val strictProvider = TianyiDriveProvider(client, server.url("/"))
    for (url in listOf(
      "https://download.cloud.189.cn/a",
      "https://gd-ctyun.ctyunxs.cn/file/a",
      "https://cdn.ctyun.cn/a",
      "https://dl.telecomjs.com/a",
      "https://cdn.chinatelecom.cn/a",
      // Provincial Telecom CDNs observed serving real Tianyi files.
      "https://qd-gzgafy-tj-home.tjtele.com/a",
      "https://media-qhxn-fj-person.qh6oss.ctyunxs.cn/a",
      // Provincial CDN families the suffix/pattern rule is meant to cover.
      "https://node.sxtele.com/a",
      "https://cdn.telecomgd.com/a",
      "https://x.hbtele.cn/a",
    )) {
      assertTrue(TianyiDriveProvider.isTrustedDownloadUrl(url.toHttpUrl()), url)
    }
    for (url in listOf(
      "http://cloud.189.cn/a",
      "https://189.cn.evil.test/a",
      "https://evil189.cn/a",
      "http://evil189.cn/a",
      "https://user@cloud.189.cn/a",
      "http://user@cloud.189.cn/a",
      "https://cloud.189.cn:8443/a",
      "http://cloud.189.cn:8080/a",
      "https://127.0.0.1/a",
      // The widened rule must not accept look-alike hosts.
      "https://tjtele.com.evil.test/a",
      "https://eviltjtele.com/a",
      "https://tjtele.com:8443/a",
      "http://qd-gzgafy-tj-home.tjtele.com/a",
      "https://telecom.evil.test/a",
      "https://telecomtj.evil/a",
      "https://eviltele.com.evil.test/a",
      "https://tjtele.org/a",
      // A looser suffix pattern accepted these invented hosts; the rule must keep rejecting them.
      "https://eviltjtele.com/a",
      "https://eviltjtele.cn/a",
      "https://abcdtele.com/a",
      "https://telecomtjx.com/a",
    )) {
      assertFalse(TianyiDriveProvider.isTrustedDownloadUrl(url.toHttpUrl()), url)
      if (url != "http://cloud.189.cn/a") {
        enqueue("""{"res_code":0,"fileDownloadUrl":"$url"}""")
        assertFalse(assertFailsWith<CloudDriveRequestException> { strictProvider.resolve("COOKIE_LOGIN_USER=x", "1") }.retryable)
      }
    }

    assertEquals(
      "https://download.cloud.189.cn/file?a=1&b=2",
      TianyiDriveProvider.normalizeDownloadUrl("http://download.cloud.189.cn/file?a=1&amp;b=2").toString(),
    )
    assertEquals(
      "https://download.cloud.189.cn/file?x=1",
      TianyiDriveProvider.normalizeDownloadUrl("//download.cloud.189.cn/file?x=1").toString(),
    )

    val loopUrl = server.url("/loop").toString()
    enqueue("""{"res_code":0,"fileDownloadUrl":"$loopUrl"}""")
    repeat(6) { server.enqueue(MockResponse.Builder().code(302).addHeader("Location", loopUrl).build()) }
    assertFalse(assertFailsWith<CloudDriveRequestException> { provider.resolve("COOKIE_LOGIN_USER=x", "1") }.retryable)

    enqueue("""{"res_code":0,"fileDownloadUrl":"$loopUrl"}""")
    server.enqueue(MockResponse.Builder().code(503).build())
    assertTrue(assertFailsWith<CloudDriveRequestException> { provider.resolve("COOKIE_LOGIN_USER=x", "1") }.retryable)

    enqueue("""{"res_code":0,"fileDownloadUrl":"$loopUrl"}""")
    server.enqueue(MockResponse.Builder().code(416).build())
    assertNull(provider.resolve("COOKIE_LOGIN_USER=x", "1").refreshedCookie)
  }

  @Test
  fun redirectsOnApiCallsAreNotFollowedAndCancellationCancelsCall() = runBlocking<Unit> {
    server.enqueue(MockResponse.Builder().code(302).addHeader("Location", server.url("/leak").toString()).build())
    assertFailsWith<IOException> { provider.list("COOKIE_LOGIN_USER=secret", TianyiDriveProvider.PERSONAL_ROOT_ID) }
    assertEquals(1, server.requestCount)
    assertNotNull(server.takeRequest())

    val task = async(Dispatchers.Default) { provider.list("COOKIE_LOGIN_USER=x", TianyiDriveProvider.PERSONAL_ROOT_ID) }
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

  private fun folder(
    id: Int,
    name: String,
    lastOpTime: String,
  ): String = """{"id":"$id","name":"$name","lastOpTime":"$lastOpTime"}"""

  private fun file(
    id: Int,
    name: String,
    size: Long,
    lastOpTime: String,
  ): String = """{"id":"$id","name":"$name","size":$size,"lastOpTime":"$lastOpTime"}"""

  private fun md5(input: String): String = MessageDigest.getInstance("MD5").digest(input.toByteArray(Charsets.UTF_8))
    .joinToString("") { "%02x".format(it) }

  private fun listResponse(
    folders: List<String>,
    files: List<String>,
    count: Int,
  ): String = """{"res_code":0,"res_message":"成功","fileListAO":{"count":$count,"folderList":[${folders.joinToString(
    ",",
  )}],"fileList":[${files.joinToString(",")}]}}"""
}
