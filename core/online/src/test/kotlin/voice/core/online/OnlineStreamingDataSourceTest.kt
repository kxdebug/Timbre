package voice.core.online

import android.net.Uri
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.test.ext.junit.runners.AndroidJUnit4
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

@RunWith(AndroidJUnit4::class)
class OnlineStreamingDataSourceTest {

  private lateinit var server: MockWebServer

  @Before
  fun setUp() {
    server = MockWebServer()
    server.start()
  }

  @After
  fun tearDown() {
    server.close()
  }

  @Test
  fun `a CDN rate limit does not invalidate or re-resolve the source URL`() {
    server.enqueue(
      MockResponse.Builder()
        .code(429)
        .addHeader("Retry-After", "30")
        .body("too many requests")
        .build(),
    )
    var resolves = 0
    var invalidations = 0
    val dataSource = OnlineStreamingDataSource(
      okHttpClient = OkHttpClient(),
      baseUrlProvider = { "" },
      tokenProvider = { "" },
      urlResolver = {
        resolves++
        ResolvedStream(server.url("/audio.mp3").toString())
      },
      onUrlRejected = {
        invalidations++
        true
      },
    )

    try {
      val error = assertFailsWith<HttpDataSource.InvalidResponseCodeException> {
        dataSource.open(dataSpec())
      }

      assertEquals(429, error.responseCode)
      assertEquals(1, resolves)
      assertEquals(0, invalidations)
      assertEquals(1, server.requestCount)
    } finally {
      dataSource.close()
    }
  }

  @Test
  fun `an expired URL is still invalidated and resolved once`() {
    server.enqueue(MockResponse.Builder().code(403).body("expired").build())
    server.enqueue(MockResponse.Builder().code(200).body("audio bytes").build())
    var resolves = 0
    var invalidations = 0
    val dataSource = OnlineStreamingDataSource(
      okHttpClient = OkHttpClient(),
      baseUrlProvider = { "" },
      tokenProvider = { "" },
      urlResolver = {
        resolves++
        ResolvedStream(server.url(if (resolves == 1) "/old.mp3" else "/new.mp3").toString())
      },
      onUrlRejected = {
        invalidations++
        true
      },
    )

    try {
      val _ = dataSource.open(dataSpec())

      assertEquals(2, resolves)
      assertEquals(1, invalidations)
      assertEquals(2, server.requestCount)
    } finally {
      dataSource.close()
    }
  }

  @Test
  fun `a transient CDN server error does not re-resolve the source URL`() {
    server.enqueue(MockResponse.Builder().code(503).build())
    var resolves = 0
    var invalidations = 0
    val dataSource = OnlineStreamingDataSource(
      OkHttpClient(),
      { "" },
      { "" },
      urlResolver = {
        resolves++
        ResolvedStream(server.url("/audio.mp3").toString())
      },
      onUrlRejected = {
        invalidations++
        true
      },
    )
    try {
      assertEquals(
        503,
        assertFailsWith<HttpDataSource.InvalidResponseCodeException> {
          dataSource.open(dataSpec())
        }.responseCode,
      )
      assertEquals(1, resolves)
      assertEquals(0, invalidations)
      assertEquals(1, server.requestCount)
    } finally {
      dataSource.close()
    }
  }

  @Test
  fun `an empty resolution is a content failure without a fabricated HTTP 404`() {
    val dataSource = OnlineStreamingDataSource(OkHttpClient(), { "" }, { "" }, urlResolver = { null })
    try {
      val error = assertFailsWith<OnlineStreamResolutionException> { dataSource.open(dataSpec()) }
      assertEquals(OnlinePlaybackErrorKind.CONTENT, error.failure.kind)
      assertEquals(null, error.failure.httpStatusCode)
      assertEquals(0, server.requestCount)
    } finally {
      dataSource.close()
    }
  }

  @Test
  fun `a refreshed url that is rejected again ends the load after two resolves`() {
    server.enqueue(MockResponse.Builder().code(403).body("expired").build())
    server.enqueue(MockResponse.Builder().code(403).body("expired again").build())
    var resolves = 0
    var invalidations = 0
    val dataSource = OnlineStreamingDataSource(
      OkHttpClient(),
      { "" },
      { "" },
      urlResolver = {
        resolves++
        ResolvedStream(server.url("/link$resolves.mp3").toString())
      },
      onUrlRejected = {
        invalidations++
        true
      },
    )
    try {
      val error = assertFailsWith<OnlineStreamResolutionException> { dataSource.open(dataSpec()) }

      assertEquals(403, error.failure.httpStatusCode)
      assertFalse(error.failure.isRetryable)
      assertEquals(2, resolves)
      assertEquals(2, invalidations)
      assertEquals(2, server.requestCount)
    } finally {
      dataSource.close()
    }
  }

  @Test
  fun `a source that keeps handing out the same dead link ends without a second request`() {
    server.enqueue(MockResponse.Builder().code(403).body("expired").build())
    var resolves = 0
    val dataSource = OnlineStreamingDataSource(
      OkHttpClient(),
      { "" },
      { "" },
      urlResolver = {
        resolves++
        ResolvedStream(server.url("/same.mp3").toString())
      },
      onUrlRejected = { true },
    )
    try {
      val error = assertFailsWith<OnlineStreamResolutionException> { dataSource.open(dataSpec()) }

      assertFalse(error.failure.isRetryable)
      assertEquals(2, resolves)
      assertEquals(1, server.requestCount)
    } finally {
      dataSource.close()
    }
  }

  private fun dataSpec(): DataSpec = DataSpec.Builder()
    .setUri(Uri.parse(OnlineUri.build("A", "book", "chapter")))
    .build()
}
