package voice.core.playback.session

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.runner.RunWith
import voice.core.online.OnlinePlaybackErrorKind
import voice.core.online.OnlineStreamResolutionException
import voice.core.online.OnlineUri
import voice.core.online.StreamResolution
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@RunWith(AndroidJUnit4::class)
class OnlineSourceLoadErrorHandlingPolicyTest {

  private val policy = OnlineSourceLoadErrorHandlingPolicy()

  @Test
  fun `cloud authorization and rate limit failures do not repeat resolution`() {
    val error = voice.core.cloudDrive.CloudDriveDataSourceException("Cloud drive media request failed (HTTP 429)")
    assertEquals(C.TIME_UNSET, policy.rateLimitRetryDelayMs(IOException(error), errorCount = 1))
    val network = voice.core.cloudDrive.CloudDriveDataSourceException("Cloud drive media read failed", retryable = true)
    assertNull(policy.rateLimitRetryDelayMs(network, errorCount = 1))
  }

  @Test
  fun `source API 429 waits out its cooldown and retries once`() {
    val error = OnlineStreamResolutionException(
      StreamResolution.Failure(
        kind = OnlinePlaybackErrorKind.NETWORK,
        detail = "HTTP 429",
        httpStatusCode = 429,
        retryAfterMs = 30_000L,
      ),
    )

    // 换章撞上限流时不能把这次 load 判死：等冷却再试一次，请求数与用户手点
    // 一次播放相同（30s 冷却 + 500ms 调度余量）
    assertEquals(30_500L, policy.rateLimitRetryDelayMs(error, errorCount = 1))
    assertEquals(C.TIME_UNSET, policy.rateLimitRetryDelayMs(error, errorCount = 2))
  }

  @Test
  fun `source API 429 without a cooldown retries after the default wait`() {
    val error = OnlineStreamResolutionException(
      StreamResolution.Failure(
        kind = OnlinePlaybackErrorKind.NETWORK,
        detail = "HTTP 429",
        httpStatusCode = 429,
      ),
    )

    assertEquals(30_500L, policy.rateLimitRetryDelayMs(error, errorCount = 1))
  }

  @Test
  fun `a source cooldown longer than the retry window still stops the load`() {
    val error = OnlineStreamResolutionException(
      StreamResolution.Failure(
        kind = OnlinePlaybackErrorKind.NETWORK,
        detail = "HTTP 429",
        httpStatusCode = 429,
        retryAfterMs = 10 * 60_000L,
      ),
    )

    assertEquals(C.TIME_UNSET, policy.rateLimitRetryDelayMs(error, errorCount = 1))
  }

  @Test
  fun `media 429 retries at most once after retry after`() {
    val error = responseError(code = 429, headers = mapOf("Retry-After" to listOf("30")))

    assertEquals(30_000L, policy.rateLimitRetryDelayMs(error, errorCount = 1))
    assertEquals(C.TIME_UNSET, policy.rateLimitRetryDelayMs(error, errorCount = 2))
  }

  @Test
  fun `media 429 without retry after stops automatic retry`() {
    val error = responseError(code = 429)

    assertEquals(C.TIME_UNSET, policy.rateLimitRetryDelayMs(error, errorCount = 1))
  }

  @Test
  fun `non-rate-limit errors keep the default retry policy`() {
    assertNull(policy.rateLimitRetryDelayMs(IOException("connection reset"), errorCount = 1))
    assertNull(policy.rateLimitRetryDelayMs(responseError(code = 503), errorCount = 1))
  }

  @Test
  fun `WebDAV HTTP rate limits keep the default policy`() {
    val error = responseError(code = 429, uri = "https://nas.example/book.mp3")
    assertNull(policy.rateLimitRetryDelayMs(error, errorCount = 1))
  }

  @Test
  fun `HLS media rate limits respect retry after`() {
    val hlsPolicy = OnlineSourceLoadErrorHandlingPolicy(onlineHls = true)
    val error = responseError(429, mapOf("retry-after" to listOf("7")), "https://cdn.example/seg.ts")
    assertEquals(7_000L, hlsPolicy.rateLimitRetryDelayMs(error, errorCount = 1))
    assertEquals(C.TIME_UNSET, hlsPolicy.rateLimitRetryDelayMs(error, errorCount = 2))
  }

  @Test
  fun `source network errors remain retryable while content and auth failures stop`() {
    val network = OnlineStreamResolutionException(StreamResolution.Failure(OnlinePlaybackErrorKind.NETWORK, "timeout"))
    assertNull(policy.rateLimitRetryDelayMs(network, errorCount = 1))
    for (kind in listOf(OnlinePlaybackErrorKind.CONTENT, OnlinePlaybackErrorKind.AUTH)) {
      val error = OnlineStreamResolutionException(StreamResolution.Failure(kind, "unavailable"))
      assertEquals(C.TIME_UNSET, policy.rateLimitRetryDelayMs(IOException(error), errorCount = 1))
    }
  }

  private fun responseError(
    code: Int,
    headers: Map<String, List<String>> = emptyMap(),
    uri: String = OnlineUri.build("A", "book", "chapter"),
  ): HttpDataSource.InvalidResponseCodeException {
    return HttpDataSource.InvalidResponseCodeException(
      code,
      "https://cdn.example/audio.mp3",
      null,
      headers,
      DataSpec.Builder().setUri(Uri.parse(uri)).build(),
      ByteArray(0),
    )
  }
}
