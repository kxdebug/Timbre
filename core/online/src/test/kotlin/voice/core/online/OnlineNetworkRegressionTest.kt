package voice.core.online

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSpec
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.runner.RunWith
import java.util.concurrent.TimeUnit
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class OnlineNetworkRegressionTest {
  @Test
  fun ol01ProgressiveDoesNotSendBearerToAnotherPortOnTheSameHost() {
    MockWebServer().use { server ->
      server.start()
      server.enqueue(MockResponse.Builder().code(200).body("audio").build())
      val url = server.url("/audio").newBuilder().host("127.0.0.1").build().toString()
      val source = OnlineStreamingDataSource(
        OkHttpClient(),
        { "http://127.0.0.1" },
        { "regression-token" },
        { ResolvedStream(url) },
        hasMeasuredDuration = { true },
      )
      try {
        val _ = source.open(spec())
        val request = assertNotNull(server.takeRequest(3, TimeUnit.SECONDS))
        assertNull(request.headers["Authorization"], "OL-01: a different effective port is another origin")
      } finally {
        source.close()
      }
    }
  }

  @Test
  fun ol01DownloaderDoesNotSendBearerToAUserInfoLookalike() = runBlocking {
    MockWebServer().use { server ->
      server.start()
      server.enqueue(MockResponse.Builder().code(200).body("audio").build())
      val url = server.url("/audio").newBuilder().host("127.0.0.1").username("fm.invalid").build().toString()
      val cache = OnlineChapterFileCache(createTempDirectory("online-auth-").toFile())
      val downloader = OnlineChapterDownloader(
        OkHttpClient(),
        OnlineRegressionStore("http://fm.invalid"),
        OnlineRegressionStore("regression-token"),
        cache,
      )

      val outcome = downloader.download(OnlineChapterRef("A", "b", "c"), ResolvedStream(url), { true }) { _, _ -> }

      assertEquals(DownloadOutcome.Stored, outcome)
      val request = assertNotNull(server.takeRequest(3, TimeUnit.SECONDS))
      assertNull(request.headers["Authorization"], "OL-01: userinfo must not authorize another host")
    }
  }

  @Test
  fun ol01SameOriginProgressiveStillAuthenticates() {
    MockWebServer().use { server ->
      server.start()
      server.enqueue(MockResponse.Builder().code(200).body("audio").build())
      val source = OnlineStreamingDataSource(
        OkHttpClient(),
        { server.url("/").toString() },
        { "regression-token" },
        { ResolvedStream(server.url("/audio").toString()) },
        hasMeasuredDuration = { true },
      )
      try {
        val _ = source.open(spec())
        assertEquals("Bearer regression-token", assertNotNull(server.takeRequest(3, TimeUnit.SECONDS)).headers["Authorization"])
      } finally {
        source.close()
      }
    }
  }

  @Test
  fun ol03IgnoredRangeReadsTheRequestedBytesRatherThanTheFileHead() {
    MockWebServer().use { server ->
      server.start()
      server.enqueue(MockResponse.Builder().code(200).body("0123456789abcdef").build())
      val source = OnlineStreamingDataSource(
        OkHttpClient(),
        { "" },
        { "" },
        { ResolvedStream(server.url("/audio").toString()) },
        hasMeasuredDuration = { true },
      )
      try {
        val _ = source.open(spec(position = 5, length = 4))
        val buffer = ByteArray(4)
        assertEquals(4, source.read(buffer, 0, buffer.size))
        assertEquals("5678", buffer.toString(Charsets.UTF_8), "OL-03: a 200 response ignored the nonzero Range")
        assertEquals(C.RESULT_END_OF_INPUT, source.read(buffer, 0, buffer.size))
        assertEquals("bytes=5-", assertNotNull(server.takeRequest(3, TimeUnit.SECONDS)).headers["Range"])
      } finally {
        source.close()
      }
    }
  }

  @Test
  fun ol03CorrectPartialResponseDoesNotSkipTheOffsetTwice() {
    MockWebServer().use { server ->
      server.start()
      server.enqueue(
        MockResponse.Builder().code(206).addHeader("Content-Range", "bytes 5-15/16").body("56789abcdef").build(),
      )
      val source = OnlineStreamingDataSource(
        OkHttpClient(),
        { "" },
        { "" },
        { ResolvedStream(server.url("/audio").toString()) },
        hasMeasuredDuration = { true },
      )
      try {
        val _ = source.open(spec(position = 5, length = 4))
        val buffer = ByteArray(4)
        assertEquals(4, source.read(buffer, 0, 4))
        assertEquals("5678", buffer.toString(Charsets.UTF_8))
      } finally {
        source.close()
      }
    }
  }

  @Test
  fun ol11CancellingARequestWaitingForHeadersFinishesBeforeItsReadTimeout() = runBlocking {
    MockWebServer().use { server ->
      server.start()
      server.enqueue(MockResponse.Builder().code(200).headersDelay(15, TimeUnit.SECONDS).body("audio").build())
      val client = OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).build()
      val cache = OnlineChapterFileCache(createTempDirectory("online-cancel-").toFile())
      val downloader = OnlineChapterDownloader(client, OnlineRegressionStore(""), OnlineRegressionStore(""), cache)
      val download = launch(Dispatchers.IO) {
        val _ = downloader.download(
          OnlineChapterRef("A", "b", "c"),
          ResolvedStream(server.url("/audio").toString()),
          { true },
        ) { _, _ -> }
      }
      try {
        assertNotNull(server.takeRequest(3, TimeUnit.SECONDS), "The network call must have started before cancellation")
        download.cancel()
        val finished = withTimeoutOrNull(1_500) {
          download.join()
          true
        } ?: false
        assertTrue(finished, "OL-11: cancellation waited for the response-header/read timeout")
      } finally {
        client.dispatcher.cancelAll()
        download.cancel()
        val _ = withTimeoutOrNull(3_000) { download.join() }
      }
    }
  }

  @Test
  fun ol11CancellingABodyReadFinishesBeforeTheServerSendsTheRest() = runBlocking {
    MockWebServer().use { server ->
      server.start()
      server.enqueue(MockResponse.Builder().code(200).body("audio".repeat(100)).throttleBody(1, 15, TimeUnit.SECONDS).build())
      val client = OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).build()
      val cache = OnlineChapterFileCache(createTempDirectory("online-body-cancel-").toFile())
      val downloader = OnlineChapterDownloader(client, OnlineRegressionStore(""), OnlineRegressionStore(""), cache)
      val ref = OnlineChapterRef("A", "b", "c")
      val receivedBody = CompletableDeferred<Unit>()
      val download = launch(Dispatchers.IO) {
        val _ = downloader.download(ref, ResolvedStream(server.url("/audio").toString()), { true }) { written, _ ->
          if (written > 0L) receivedBody.complete(Unit)
        }
      }
      try {
        assertNotNull(server.takeRequest(3, TimeUnit.SECONDS))
        assertTrue(
          withTimeoutOrNull(3_000) {
            receivedBody.await()
            true
          } ?: false,
          "The body must have produced bytes before cancellation",
        )
        download.cancel()
        val finished = withTimeoutOrNull(1_500) {
          download.join()
          true
        } ?: false
        assertTrue(finished, "OL-11: cancellation did not interrupt the blocked body read")
      } finally {
        client.dispatcher.cancelAll()
        download.cancel()
        val _ = withTimeoutOrNull(3_000) { download.join() }
      }
    }
  }

  private fun spec(
    position: Long = 0,
    length: Long = C.LENGTH_UNSET.toLong(),
  ): DataSpec = DataSpec.Builder()
    .setUri(Uri.parse(OnlineUri.build("A", "b", "c")))
    .setPosition(position)
    .setLength(length)
    .build()
}
