package voice.core.baidu

import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import voice.core.cloudDrive.CloudDriveRequestException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class BaiduDriveIdentityRegressionTest {
  private lateinit var server: MockWebServer
  private lateinit var client: OkHttpClient
  private lateinit var provider: BaiduDriveProvider
  private val relocated = AtomicBoolean(false)
  private val missing = AtomicBoolean(false)
  private val downloadedPaths = ConcurrentLinkedQueue<String>()

  @Before
  fun setUp() {
    server = MockWebServer()
    server.dispatcher = object : Dispatcher() {
      override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
        "/api/list" -> when (request.url.queryParameter("dir")) {
          "/" -> json(
            listOf(
              entry(100, "/Books/old", directory = true),
              entry(888, "/Books/old.mp3"),
            ).joinToString(",", "{\"errno\":0,\"list\":[", "]}"),
          )
          "/Books/old" -> json("""{"errno":0,"list":[${entry(222, "/Books/old/replacement.mp3")}]}""")
          "/Books/renamed" -> json("""{"errno":0,"list":[${entry(111, "/Books/renamed/original.mp3")}]}""")
          else -> json("""{"errno":-9}""")
        }
        "/api/filemetas" -> when (request.url.queryParameter("fsids")) {
          "[100]" -> json(
            """{"errno":0,"info":[${entry(100, if (relocated.get()) "/Books/renamed" else "/Books/old", directory = true)}]}""",
          )
          "[888]" -> when {
            missing.get() -> json("""{"errno":-9}""")
            request.url.queryParameter("dlink") == "1" -> json("""{"errno":9019}""")
            else -> json("""{"errno":0,"info":[${entry(888, if (relocated.get()) "/Books/renamed.mp3" else "/Books/old.mp3")}]}""")
          }
          else -> json("""{"errno":-9}""")
        }
        "/rest/2.0/pcs/file" -> {
          downloadedPaths.add(request.url.queryParameter("path").orEmpty())
          MockResponse.Builder().code(206).addHeader("Content-Range", "bytes 0-0/1").body("x").build()
        }
        else -> MockResponse.Builder().code(404).build()
      }
    }
    server.start()
    client = OkHttpClient()
    provider = BaiduDriveProvider(client, server.url("/"), server.url("/")) { url ->
      url.host == server.hostName && url.port == server.port
    }
  }

  @After
  fun tearDown() {
    server.close()
    client.connectionPool.evictAll()
    client.dispatcher.executorService.shutdown()
  }

  @Test
  fun folderIdentitySurvivesReuseOfItsCachedPath() = runBlocking<Unit> {
    val _ = provider.list("BDUSS=validation-only", BaiduDriveProvider.ROOT_ID)
    relocated.set(true)

    val listing = provider.list("BDUSS=validation-only", "100")

    assertEquals(listOf("111"), listing.entries.map { it.id }, "A renamed folder must not list the replacement at its old path")
  }

  @Test
  fun downloadFallbackRevalidatesPathAfterSigningFailure() = runBlocking<Unit> {
    val _ = provider.list("BDUSS=validation-only", BaiduDriveProvider.ROOT_ID)
    relocated.set(true)

    val stream = provider.resolve("BDUSS=validation-only", "888")

    assertEquals(listOf("/Books/renamed.mp3"), downloadedPaths.toList())
    assertFalse(stream.url.contains("old.mp3"))
  }

  @Test
  fun missingFileCannotDownloadReplacementAtItsCachedPath() = runBlocking<Unit> {
    val _ = provider.list("BDUSS=validation-only", BaiduDriveProvider.ROOT_ID)
    missing.set(true)

    assertFailsWith<CloudDriveRequestException> { provider.resolve("BDUSS=validation-only", "888") }
    assertEquals(emptyList(), downloadedPaths.toList(), "A failed identity lookup must not authorize a cached-path download")
  }

  private fun json(body: String): MockResponse = MockResponse.Builder().body(body).build()

  private fun entry(
    id: Int,
    path: String,
    directory: Boolean = false,
  ): String = """{"fs_id":$id,"path":"$path","server_filename":"${path.substringAfterLast(
    '/',
  )}","isdir":${if (directory) 1 else 0},"size":42,"server_mtime":1700000000}"""
}
