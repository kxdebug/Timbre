package voice.core.online

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSpec
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.util.concurrent.TimeUnit
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@RunWith(AndroidJUnit4::class)
class OnlineNetworkBoundaryRegressionTest {
  @Test
  fun ol01AnEmptyConfiguredBaseNeverAuthorizesAProgressiveRequest() {
    MockWebServer().use { server ->
      server.start()
      server.enqueue(MockResponse.Builder().code(200).body("audio").build())
      val source = source(server, base = "", token = "regression-token")
      try {
        val _ = source.open(spec())
        assertNull(assertNotNull(server.takeRequest(3, TimeUnit.SECONDS)).headers["Authorization"])
      } finally {
        source.close()
      }
    }
  }

  @Test
  fun ol01ChangingTheSchemeDoesNotAuthorizeTheSameHostAndPort() {
    MockWebServer().use { server ->
      server.start()
      server.enqueue(MockResponse.Builder().code(200).body("audio").build())
      val source = source(server, base = server.url("/").newBuilder().scheme("https").build().toString(), token = "regression-token")
      try {
        val _ = source.open(spec())
        assertNull(assertNotNull(server.takeRequest(3, TimeUnit.SECONDS)).headers["Authorization"])
      } finally {
        source.close()
      }
    }
  }

  @Test
  fun ol01ASameOriginDownloadRetainsBearerAndSourceHeaders() = runBlocking {
    MockWebServer().use { server ->
      server.start()
      server.enqueue(MockResponse.Builder().code(200).body("audio").build())
      val cache = OnlineChapterFileCache(createTempDirectory("online-origin-control-").toFile())
      val downloader = OnlineChapterDownloader(
        OkHttpClient(),
        OnlineRegressionStore(server.url("/api/").toString()),
        OnlineRegressionStore("regression-token"),
        cache,
      )
      val result = downloader.download(
        OnlineChapterRef("A", "book", "c1"),
        ResolvedStream(server.url("/audio").toString(), mapOf("Cookie" to "synthetic=session", "Referer" to "https://source.example/")),
        { true },
      ) { _, _ -> }
      assertEquals(DownloadOutcome.Stored, result)
      val request = assertNotNull(server.takeRequest(3, TimeUnit.SECONDS))
      assertEquals("Bearer regression-token", request.headers["Authorization"])
      assertEquals("synthetic=session", request.headers["Cookie"])
      assertEquals("https://source.example/", request.headers["Referer"])
    }
  }

  @Test
  fun ol01ExplicitSourceAuthorizationStillOverridesTheServerBearer() = runBlocking {
    MockWebServer().use { server ->
      server.start()
      server.enqueue(MockResponse.Builder().code(200).body("audio").build())
      val cache = OnlineChapterFileCache(createTempDirectory("online-source-auth-").toFile())
      val downloader = OnlineChapterDownloader(
        OkHttpClient(),
        OnlineRegressionStore(server.url("/").toString()),
        OnlineRegressionStore("regression-token"),
        cache,
      )
      val result = downloader.download(
        OnlineChapterRef("A", "book", "c1"),
        ResolvedStream(server.url("/audio").toString(), mapOf("Authorization" to "Source synthetic")),
        { true },
      ) { _, _ -> }
      assertEquals(DownloadOutcome.Stored, result)
      assertEquals("Source synthetic", assertNotNull(server.takeRequest(3, TimeUnit.SECONDS)).headers["Authorization"])
    }
  }

  @Test
  fun ol03AnIgnoredOpenEndedRangeReportsOnlyTheRemainingBytes() {
    MockWebServer().use { server ->
      server.start()
      server.enqueue(MockResponse.Builder().code(200).body("0123456789abcdef").build())
      val source = source(server)
      try {
        assertEquals(11L, source.open(spec(position = 5)))
        assertEquals("56789abcdef", readAll(source))
      } finally {
        source.close()
      }
    }
  }

  @Test
  fun ol03AnIgnoredRangeClampsTheRequestedWindowAtEof() {
    MockWebServer().use { server ->
      server.start()
      server.enqueue(MockResponse.Builder().code(200).body("0123456789abcdef").build())
      val source = source(server)
      try {
        assertEquals(2L, source.open(spec(position = 14, length = 9)))
        assertEquals("ef", readAll(source))
      } finally {
        source.close()
      }
    }
  }

  @Test
  fun ol03AnIgnoredRangeAtEofIsEmptyAndPastEofFailsBeforeReadingAudio() {
    MockWebServer().use { server ->
      server.start()
      repeat(2) { server.enqueue(MockResponse.Builder().code(200).body("0123456789abcdef").build()) }
      val atEof = source(server)
      try {
        assertEquals(0L, atEof.open(spec(position = 16)))
        assertEquals("", readAll(atEof))
      } finally {
        atEof.close()
      }
      val pastEof = source(server)
      try {
        assertFailsWith<EOFException> { pastEof.open(spec(position = 17)) }
        assertNull(pastEof.uri)
      } finally {
        pastEof.close()
      }
    }
  }

  private fun source(
    server: MockWebServer,
    base: String = "",
    token: String = "",
  ): OnlineStreamingDataSource = OnlineStreamingDataSource(
    OkHttpClient(),
    { base },
    { token },
    { ResolvedStream(server.url("/audio").toString()) },
    hasMeasuredDuration = { true },
  )

  private fun spec(
    position: Long = 0,
    length: Long = C.LENGTH_UNSET.toLong(),
  ): DataSpec = DataSpec.Builder()
    .setUri(Uri.parse(OnlineUri.build("A", "book", "c1")))
    .setPosition(position)
    .setLength(length)
    .build()

  private fun readAll(source: OnlineStreamingDataSource): String {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(4)
    while (true) {
      val read = source.read(buffer, 0, buffer.size)
      if (read == C.RESULT_END_OF_INPUT) break
      output.write(buffer, 0, read)
    }
    return output.toString(Charsets.UTF_8.name())
  }
}
