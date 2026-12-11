package voice.core.cloudDrive

import androidx.media3.common.C
import androidx.media3.datasource.DataSpec
import androidx.test.ext.junit.runners.AndroidJUnit4
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

@RunWith(AndroidJUnit4::class)
class CloudDriveDataSourceTest {
  private lateinit var server: MockWebServer
  private val uri = CloudDriveUri.create("quark", "account", "file")

  @Before fun setUp() {
    server = MockWebServer()
    server.start()
  }

  @After fun tearDown() {
    server.close()
  }

  @Test fun resolutionFailuresKeepRetryClassificationWithoutSecrets() {
    val failures = listOf(
      CloudDriveRequestException("secret", true) to true,
      java.net.SocketTimeoutException("secret") to true,
      CloudDriveRequestException("secret", false) to false,
      CloudDriveAuthenticationException() to false,
      IOException("secret") to false,
    )
    for ((failure, retryable) in failures) {
      val source = CloudDriveDataSource { _, _ -> throw failure }
      val error = assertFailsWith<CloudDriveDataSourceException> { source.open(DataSpec(uri)) }
      assertEquals(retryable, error.retryable)
      assertFalse(error.toString().contains("secret"))
      assertEquals(null, error.cause)
    }
  }

  @Test fun rangeAndHeadersSurviveAnExpiredLinkRefresh() {
    server.enqueue(MockResponse.Builder().code(403).build())
    server.enqueue(MockResponse.Builder().code(206).setHeader("Content-Range", "bytes 5-7/10").body("fgh").build())
    val resolutions = mutableListOf<Boolean>()
    val source = CloudDriveDataSource { _, refresh ->
      resolutions += refresh
      CloudDriveStream(server.url(if (refresh) "/fresh" else "/old").toString(), mapOf("Cookie" to "session=value"))
    }
    try {
      assertEquals(3L, source.open(DataSpec.Builder().setUri(uri).setPosition(5).setLength(3).build()))
      val bytes = ByteArray(3)
      assertEquals(3, source.read(bytes, 0, bytes.size))
      assertEquals("fgh", bytes.decodeToString())
      assertEquals(C.RESULT_END_OF_INPUT, source.read(bytes, 0, bytes.size))
      assertEquals(uri, source.uri)
      assertEquals(listOf(false, true), resolutions)
      repeat(2) {
        val request = server.takeRequest()
        assertEquals("bytes=5-7", request.headers["Range"])
        assertEquals("identity", request.headers["Accept-Encoding"])
        assertEquals("session=value", request.headers["Cookie"])
      }
    } finally {
      source.close()
    }
  }

  @Test fun rateLimitNeverRefreshesTheLink() {
    server.enqueue(MockResponse.Builder().code(429).build())
    val resolutions = mutableListOf<Boolean>()
    val source = CloudDriveDataSource { _, refresh ->
      resolutions += refresh
      CloudDriveStream(server.url("/signed?secret=private").toString())
    }
    val error = assertFailsWith<IOException> { source.open(DataSpec(uri)) }
    assertEquals(listOf(false), resolutions)
    assertFalse(error.message.orEmpty().contains("private"))
    assertEquals(1, server.requestCount)
  }

  @Test fun authenticationFailureRefreshesOnlyOnce() {
    repeat(2) { server.enqueue(MockResponse.Builder().code(403).build()) }
    val resolutions = mutableListOf<Boolean>()
    val source = CloudDriveDataSource { _, refresh ->
      resolutions += refresh
      CloudDriveStream(server.url("/unchanged").toString())
    }
    assertFailsWith<IOException> { source.open(DataSpec(uri)) }
    assertEquals(listOf(false, true), resolutions)
    assertEquals(2, server.requestCount)
  }

  @Test fun redirectsDoNotForwardCredentials() {
    server.enqueue(MockResponse.Builder().code(302).setHeader("Location", server.url("/other")).build())
    val source = CloudDriveDataSource { _, _ ->
      CloudDriveStream(server.url("/audio").toString(), mapOf("Cookie" to "private"))
    }
    assertFailsWith<IOException> { source.open(DataSpec(uri)) }
    assertEquals(1, server.requestCount)
  }

  @Test fun incorrectRangeIsRejected() {
    server.enqueue(MockResponse.Builder().code(206).setHeader("Content-Range", "bytes 0-2/10").body("abc").build())
    val source = CloudDriveDataSource { _, _ -> CloudDriveStream(server.url("/audio").toString()) }
    assertFailsWith<IOException> {
      source.open(DataSpec.Builder().setUri(uri).setPosition(5).build())
    }
  }

  @Test fun ignoredRangeDoesNotPlayWrongBytes() {
    server.enqueue(MockResponse.Builder().body("abcdefghij").build())
    val source = CloudDriveDataSource { _, _ -> CloudDriveStream(server.url("/audio").toString()) }
    assertFailsWith<IOException> {
      source.open(DataSpec.Builder().setUri(uri).setPosition(5).build())
    }
  }
}
