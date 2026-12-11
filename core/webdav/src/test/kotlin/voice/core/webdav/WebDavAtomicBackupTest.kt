package voice.core.webdav

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class WebDavAtomicBackupTest {
  private lateinit var server: MockWebServer
  private lateinit var config: WebDavServer
  private val client = WebDavClient()

  @Before
  fun setUp() {
    server = MockWebServer()
    server.start()
    config = WebDavServer("nas", "NAS", server.url("/dav").toString(), "user", "")
  }

  @After
  fun tearDown() {
    server.close()
  }

  @Test
  fun `new automatic file refuses to overwrite a concurrently created destination`() = runTest {
    server.enqueue(response(201))
    server.enqueue(response(412))
    server.enqueue(response(204))
    val destination = server.url("/dav/backup.json").toString()

    val failure = assertFailsWith<WebDavException.Http> {
      client.putAtomically(config, "secret", destination, "backup".toByteArray(), "application/json", WebDavWriteCondition.Missing)
    }

    assertEquals(412, failure.code)
    val put = takeRequest()
    val move = takeRequest()
    val cleanup = takeRequest()
    assertEquals("PUT", put.method)
    assertNotEquals("/dav/backup.json", put.url.encodedPath)
    assertEquals("backup", put.body?.utf8())
    assertEquals("MOVE", move.method)
    assertEquals(destination, move.headers["Destination"])
    assertEquals("F", move.headers["Overwrite"])
    assertNull(move.headers["If"])
    assertEquals("DELETE", cleanup.method)
    assertEquals(put.url.encodedPath, cleanup.url.encodedPath)
  }

  @Test
  fun `pre-commit guard prevents move and removes only the staged file`() = runTest {
    server.enqueue(response(201))
    server.enqueue(response(204))

    assertFailsWith<IOException> {
      client.putAtomically(
        config,
        "secret",
        server.url("/dav/backup.json").toString(),
        byteArrayOf(1),
        "application/json",
        WebDavWriteCondition.Missing,
      ) { false }
    }

    val put = takeRequest()
    val cleanup = takeRequest()
    assertEquals("PUT", put.method)
    assertEquals("DELETE", cleanup.method)
    assertEquals(put.url.encodedPath, cleanup.url.encodedPath)
    assertEquals(2, server.requestCount)
  }

  @Test
  fun `replacement binds the destination entity tag rather than the temporary file`() = runTest {
    server.enqueue(response(201))
    server.enqueue(response(204))
    val destination = server.url("/dav/backup%20name.json").toString()

    client.putAtomically(
      config,
      "secret",
      destination,
      byteArrayOf(1),
      "application/json",
      WebDavWriteCondition.MatchingEntityTag("\"version-7\""),
    )

    val put = takeRequest()
    val move = takeRequest()
    assertEquals("MOVE", move.method)
    assertEquals("T", move.headers["Overwrite"])
    assertEquals("<$destination> ([\"version-7\"])", move.headers["If"])
    assertEquals("no-cache", move.headers["Cache-Control"])
    assertEquals(put.url.encodedPath, move.url.encodedPath)
    assertEquals(2, server.requestCount)
  }

  @Test
  fun `rejected destination version removes only the staging file`() = runTest {
    server.enqueue(response(201))
    server.enqueue(response(412))
    server.enqueue(response(204))
    val destination = server.url("/dav/backup.json").toString()

    val failure = assertFailsWith<WebDavException.Http> {
      client.putAtomically(
        config,
        "secret",
        destination,
        byteArrayOf(1),
        "application/json",
        WebDavWriteCondition.MatchingEntityTag("\"old\""),
      )
    }

    assertEquals(412, failure.code)
    val put = takeRequest()
    val move = takeRequest()
    val cleanup = takeRequest()
    assertEquals("<$destination> ([\"old\"])", move.headers["If"])
    assertEquals("DELETE", cleanup.method)
    assertEquals(put.url.encodedPath, cleanup.url.encodedPath)
    assertNotEquals("/dav/backup.json", cleanup.url.encodedPath)
  }

  @Test
  fun `unsupported move preserves the target without direct put fallback`() = runTest {
    server.enqueue(response(201))
    server.enqueue(response(405))
    server.enqueue(response(204))

    assertFailsWith<IOException> {
      client.putAtomically(config, "secret", server.url("/dav/backup.json").toString(), byteArrayOf(1), "application/json")
    }

    assertEquals("PUT", takeRequest().method)
    assertEquals("MOVE", takeRequest().method)
    assertEquals("DELETE", takeRequest().method)
    assertEquals(3, server.requestCount)
  }

  @Test
  fun `multistatus is not accepted as a successful file commit`() = runTest {
    server.enqueue(response(201))
    server.enqueue(response(207))
    server.enqueue(response(204))

    val failure = assertFailsWith<WebDavException.Http> {
      client.putAtomically(config, "secret", server.url("/dav/backup.json").toString(), byteArrayOf(1), "application/json")
    }
    assertEquals(207, failure.code)
  }

  @Test
  fun `content and strong validator are read from the same bounded response`() = runTest {
    server.enqueue(MockResponse.Builder().code(200).setHeader("ETag", "\"v1\"").body("backup").build())

    val downloaded = checkNotNull(client.getVersionedBytes(config, "secret", server.url("/dav/backup.json").toString(), 6))

    assertContentEquals("backup".toByteArray(), downloaded.bytes)
    assertEquals("\"v1\"", downloaded.strongEntityTag)
    assertEquals("no-cache", takeRequest().headers["Cache-Control"])
  }

  @Test
  fun `oversized downloads fail before restoring content`() = runTest {
    server.enqueue(MockResponse.Builder().code(200).body("seven!!").build())

    assertFailsWith<IOException> {
      val _ = client.getVersionedBytes(config, "secret", server.url("/dav/backup.json").toString(), 6)
    }
  }

  @Test
  fun `weak missing and malformed validators cannot authorize replacement`() {
    listOf(null, "", "W/\"weak\"", "unquoted", "\"bad\nvalue\"", "\"bad\"quote\"").forEach { tag ->
      assertNull(WebDavVersionedBytes(byteArrayOf(), tag).strongEntityTag)
      if (tag != null) assertFailsWith<IllegalArgumentException> { val _ = WebDavWriteCondition.MatchingEntityTag(tag) }
    }
    assertTrue(WebDavWriteCondition.MatchingEntityTag("\"\"").value.isNotEmpty())
  }

  @Test
  fun `move redirects cannot masquerade as a committed backup`() = runTest {
    server.enqueue(response(201))
    server.enqueue(MockResponse.Builder().code(302).setHeader("Location", "/login").build())
    server.enqueue(response(200))
    val destination = server.url("/dav/backup.json").toString()

    val failure = assertFailsWith<WebDavException.Http> {
      client.putAtomically(config, "secret", destination, byteArrayOf(1), "application/json")
    }

    assertEquals(302, failure.code)
    val put = takeRequest()
    assertEquals("PUT", put.method)
    assertEquals("MOVE", takeRequest().method)
    val cleanup = takeRequest()
    assertEquals("DELETE", cleanup.method)
    assertEquals(put.url.encodedPath, cleanup.url.encodedPath)
    assertEquals(3, server.requestCount)
  }

  @Test
  fun `staging redirects cannot masquerade as an uploaded file`() = runTest {
    server.enqueue(MockResponse.Builder().code(302).setHeader("Location", "/login").build())
    server.enqueue(response(200))
    server.enqueue(response(204))

    val failure = assertFailsWith<WebDavException.Http> {
      client.putAtomically(config, "secret", server.url("/dav/backup.json").toString(), byteArrayOf(1), "application/json")
    }

    assertEquals(302, failure.code)
    val put = takeRequest()
    val cleanup = takeRequest()
    assertEquals("PUT", put.method)
    assertEquals("DELETE", cleanup.method)
    assertEquals(put.url.encodedPath, cleanup.url.encodedPath)
    assertEquals(2, server.requestCount)
  }

  @Test
  fun `backup reads refuse a redirected response from another resource`() = runTest {
    server.enqueue(MockResponse.Builder().code(302).setHeader("Location", "/login").build())
    server.enqueue(MockResponse.Builder().code(200).body("{}").build())

    val failure = assertFailsWith<WebDavException.Http> {
      val _ = client.getVersionedBytes(config, "secret", server.url("/dav/backup.json").toString(), 64)
    }

    assertEquals(302, failure.code)
    assertEquals(1, server.requestCount)
  }

  @Test
  fun `cancelling a slow response releases the body reader`() = kotlinx.coroutines.runBlocking {
    server.enqueue(
      MockResponse.Builder().code(200).body("x".repeat(1024))
        .throttleBody(1, 100, java.util.concurrent.TimeUnit.MILLISECONDS).build(),
    )
    val download = launch(kotlinx.coroutines.Dispatchers.IO) {
      val _ = client.getVersionedBytes(config, "secret", server.url("/dav/backup.json").toString(), 2048)
    }
    val request = withContext(kotlinx.coroutines.Dispatchers.IO) { takeRequest() }
    assertEquals("GET", request.method)
    kotlinx.coroutines.delay(250)

    download.cancel()
    kotlinx.coroutines.withTimeout(3_000) { download.join() }

    assertTrue(download.isCancelled)
  }

  private fun takeRequest(): mockwebserver3.RecordedRequest = checkNotNull(
    server.takeRequest(5, java.util.concurrent.TimeUnit.SECONDS),
  ) { "Expected a WebDAV request within five seconds" }

  private fun response(code: Int): MockResponse = MockResponse.Builder().code(code).build()
}
