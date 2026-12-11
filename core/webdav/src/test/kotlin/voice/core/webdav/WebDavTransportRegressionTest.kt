package voice.core.webdav

import android.app.Application
import androidx.media3.datasource.DataSpec
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Request
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class WebDavTransportRegressionTest {
  private lateinit var fixture: WebDavRegressionFixture

  @Before
  fun setUp() {
    fixture = WebDavRegressionFixture(ApplicationProvider.getApplicationContext<Application>())
  }

  @After
  fun tearDown() {
    fixture.close()
  }

  @Test
  fun wdT01RedirectedOriginCannotAcquireDigestCredentials() {
    val foreign = MockWebServer()
    val foreignAuthorizations = CopyOnWriteArrayList<String>()
    foreign.dispatcher = object : Dispatcher() {
      override fun dispatch(request: RecordedRequest): MockResponse {
        val authorization = request.headers["Authorization"].orEmpty()
        foreignAuthorizations += authorization
        return if (authorization.isEmpty()) {
          MockResponse.Builder().code(401)
            .setHeader("WWW-Authenticate", "Digest realm=\"foreign\", nonce=\"foreign-nonce\", qop=\"auth\", algorithm=MD5")
            .build()
        } else {
          MockResponse.Builder().code(200).body("foreign-response").build()
        }
      }
    }
    foreign.start()
    try {
      val foreignUrl = foreign.url("/capture").newBuilder().host("127.0.0.1").build()
      fixture.server.enqueue(MockResponse.Builder().code(302).setHeader("Location", foreignUrl).build())
      val request = Request.Builder().url(fixture.server.url("/dav/audio.mp3"))
        .header("Authorization", fixture.client.authHeader(fixture.config, WebDavRegressionFixture.PASSWORD))
        .build()
      val client = fixture.client.clientFor(fixture.config, WebDavRegressionFixture.PASSWORD).newBuilder()
        .callTimeout(5, TimeUnit.SECONDS).build()
      var observed: ObservedResponse? = null
      var refused: IOException? = null
      try {
        observed = client.newCall(request).execute().use { response ->
          val priorCodes = generateSequence(response.priorResponse) { it.priorResponse }.map { it.code }.toList()
          ObservedResponse(code = response.code, body = response.body.string(), priorCodes = priorCodes)
        }
      } catch (failure: IOException) {
        refused = failure
      }
      if (refused != null) {
        // Refusing the out-of-scope redirect outright is safe, but it must be a transport failure
        // that neither contacts the foreign origin nor carries credentials there.
        assertEquals(0, foreign.requestCount, "A refused redirect must not contact the foreign origin: $refused")
        assertEquals(0, foreignAuthorizations.size, "A refused redirect must not send credentials: $refused")
      } else {
        val actual = checkNotNull(observed) { "The request must either fail or produce a response" }
        // The redirected request must reach the foreign origin, but only unauthenticated: the Digest
        // challenge has to stay unanswered, so the foreign origin never returns its protected body.
        assertEquals(401, actual.code, "The foreign Digest challenge must stay unanswered: $actual")
        assertEquals("", actual.body, "An answered foreign challenge would return its protected body: $actual")
        assertEquals(listOf(302), actual.priorCodes, "The only hop may be the original redirect: $actual")
        assertEquals(1, foreign.requestCount, "The redirected request must reach the foreign origin exactly once")
        assertEquals(listOf(""), foreignAuthorizations.toList(), "The redirected request must carry no credentials")
      }
      assertEquals(1, fixture.server.requestCount)
      assertTrue(
        foreignAuthorizations.none { it.isNotEmpty() },
        "A foreign origin received original credentials: $foreignAuthorizations",
      )
    } finally {
      foreign.close()
    }
  }

  @Test
  fun sameOriginDigestStillAuthenticates() {
    val authorizations = CopyOnWriteArrayList<String>()
    fixture.server.dispatcher = object : Dispatcher() {
      override fun dispatch(request: RecordedRequest): MockResponse {
        val authorization = request.headers["Authorization"].orEmpty()
        authorizations += authorization
        return if (authorization.startsWith("Digest ")) {
          MockResponse.Builder().code(200).body("same-origin").build()
        } else {
          MockResponse.Builder().code(401)
            .setHeader("WWW-Authenticate", "Digest realm=\"dav\", nonce=\"dav-nonce\", qop=\"auth\", algorithm=MD5")
            .build()
        }
      }
    }
    val request = Request.Builder().url(fixture.server.url("/dav/audio.mp3")).build()
    fixture.client.clientFor(fixture.config, WebDavRegressionFixture.PASSWORD)
      .newCall(request).execute().use { response ->
        assertEquals(200, response.code)
        assertEquals("same-origin", response.body.string())
      }
    assertTrue(authorizations.any { it.startsWith("Digest ") })
  }

  @Test
  fun wdT04FailedSelfStatusIsNotAnEmptyDirectory() = runTest {
    fixture.server.enqueue(regressionDavSelfFailure("/dav/"))
    assertFails("A 207 containing a 503 for the requested directory must fail") {
      fixture.client.list(fixture.config, WebDavRegressionFixture.PASSWORD, fixture.config.baseUrl)
    }
    assertEquals(1, fixture.server.requestCount)
  }

  @Test
  fun successfulEmptyDirectoryRemainsAValidEmptyListing() = runTest {
    fixture.server.enqueue(regressionDavListing("/dav/"))
    assertEquals(
      emptyList(),
      fixture.client.list(fixture.config, WebDavRegressionFixture.PASSWORD, fixture.config.baseUrl),
    )
  }

  @Test
  fun wdT05WrongContentRangeCannotBeRead() {
    val content = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz--"
    fixture.server.enqueue(
      MockResponse.Builder().code(206).setHeader("Content-Range", "bytes 0-9/${content.length}")
        .body(content.take(10)).build(),
    )
    val url = fixture.server.url("/dav/audio.mp3").toString()
    val request = DataSpec.Builder().setUri(url).setPosition(40).setLength(10).build()
    val result = runCatching { readRegressionBytes(fixture.dataSourceFactory(), request) }
    assertTrue(
      result.exceptionOrNull() is IOException,
      "Wrong range was accepted: exception=${result.exceptionOrNull()}, bytes=${result.getOrNull()?.decodeToString()}",
    )
  }

  @Test
  fun correctRangeReturnsRequestedBytes() {
    val content = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz--"
    fixture.server.enqueue(
      MockResponse.Builder().code(206).setHeader("Content-Range", "bytes 40-49/${content.length}")
        .body(content.substring(40, 50)).build(),
    )
    val request = DataSpec.Builder().setUri(fixture.server.url("/dav/audio.mp3").toString())
      .setPosition(40).setLength(10).build()
    assertContentEquals(content.substring(40, 50).toByteArray(), readRegressionBytes(fixture.dataSourceFactory(), request))
    assertEquals("bytes=40-49", fixture.server.takeRequest(1, TimeUnit.SECONDS)?.headers?.get("Range"))
  }

  @Test
  fun invalidPartialResponseMetadataCannotBeRead() {
    val ranges = listOf(
      null,
      "bytes 40-49/49",
      "bytes 40-39/64",
      "bytes 40-50/64",
      "bytes 40-48/64",
      "bytes 40-49/9223372036854775808",
      "items 40-49/64",
    )
    for (range in ranges) {
      val response = MockResponse.Builder().code(206).body("0123456789")
      if (range != null) {
        val _ = response.setHeader("Content-Range", range)
      }
      fixture.server.enqueue(response.build())
      val request = DataSpec.Builder().setUri(fixture.server.url("/dav/audio.mp3").toString())
        .setPosition(40).setLength(10).build()
      assertFailsWith<IOException>("Invalid Content-Range was accepted: $range") {
        readRegressionBytes(fixture.dataSourceFactory(), request)
      }
    }
  }

  @Test
  fun correctRangeWithUnknownTotalReturnsRequestedBytes() {
    fixture.server.enqueue(MockResponse.Builder().code(206).setHeader("Content-Range", "bytes 40-49/*").body("0123456789").build())
    val request = DataSpec.Builder().setUri(fixture.server.url("/dav/audio.mp3").toString())
      .setPosition(40).setLength(10).build()
    assertContentEquals("0123456789".toByteArray(), readRegressionBytes(fixture.dataSourceFactory(), request))
  }

  @Test
  fun serverIgnoringRangeIsSkippedCorrectly() {
    val content = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz--"
    fixture.server.enqueue(MockResponse.Builder().code(200).body(content).build())
    val request = DataSpec.Builder().setUri(fixture.server.url("/dav/audio.mp3").toString())
      .setPosition(40).setLength(10).build()
    assertContentEquals(content.substring(40, 50).toByteArray(), readRegressionBytes(fixture.dataSourceFactory(), request))
  }

  /** One executed response with its redirect chain, so a followed hop cannot hide behind the final code. */
  private data class ObservedResponse(
    val code: Int,
    val body: String,
    val priorCodes: List<Int>,
  )
}
