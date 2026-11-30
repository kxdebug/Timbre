package voice.core.playback.player

import voice.core.online.OnlinePlaybackErrorKind
import voice.core.online.OnlinePrefetchFailureReason
import voice.core.online.StreamResolution
import kotlin.test.Test
import kotlin.test.assertEquals

class PreloadFailurePolicyTest {

  private fun failure(
    kind: OnlinePlaybackErrorKind = OnlinePlaybackErrorKind.NETWORK,
    httpStatusCode: Int? = null,
    retryAfterMs: Long? = null,
    isRetryable: Boolean = kind == OnlinePlaybackErrorKind.NETWORK &&
      (httpStatusCode == null || httpStatusCode == 408 || httpStatusCode in 500..599),
  ) = StreamResolution.Failure(
    kind = kind,
    detail = "test",
    httpStatusCode = httpStatusCode,
    retryAfterMs = retryAfterMs,
    isRetryable = isRetryable,
  )

  @Test
  fun `a rate limit without retry after pauses a minute`() {
    assertEquals(
      PreloadFailurePolicy.DEFAULT_BACKOFF_MS,
      PreloadFailurePolicy.backoffMs(failure(httpStatusCode = 429)),
    )
  }

  @Test
  fun `a rate limit honors retry after`() {
    assertEquals(
      90_000L,
      PreloadFailurePolicy.backoffMs(failure(httpStatusCode = 429, retryAfterMs = 90_000L)),
    )
  }

  @Test
  fun `a tiny retry after is raised to the minimum`() {
    assertEquals(
      PreloadFailurePolicy.MIN_BACKOFF_MS,
      PreloadFailurePolicy.backoffMs(failure(httpStatusCode = 429, retryAfterMs = 1_000L)),
    )
  }

  @Test
  fun `a long retry after is capped so it cannot block a session`() {
    assertEquals(
      PreloadFailurePolicy.MAX_BACKOFF_MS,
      PreloadFailurePolicy.backoffMs(failure(httpStatusCode = 429, retryAfterMs = 3 * 60 * 60_000L)),
    )
  }

  @Test
  fun `a chapter without audio is skipped for ten minutes`() {
    assertEquals(
      PreloadFailurePolicy.CONTENT_BACKOFF_MS,
      PreloadFailurePolicy.backoffMs(failure(kind = OnlinePlaybackErrorKind.CONTENT)),
    )
  }

  @Test
  fun `an auth failure pauses five minutes`() {
    assertEquals(
      PreloadFailurePolicy.AUTH_BACKOFF_MS,
      PreloadFailurePolicy.backoffMs(failure(kind = OnlinePlaybackErrorKind.AUTH)),
    )
  }

  @Test
  fun `a transient network error pauses a minute`() {
    assertEquals(
      PreloadFailurePolicy.TRANSIENT_BACKOFF_MS,
      PreloadFailurePolicy.backoffMs(failure()),
    )
    assertEquals(
      PreloadFailurePolicy.TRANSIENT_BACKOFF_MS,
      PreloadFailurePolicy.backoffMs(failure(httpStatusCode = 503)),
    )
  }

  @Test
  fun `a dead signed link pauses five minutes`() {
    assertEquals(
      PreloadFailurePolicy.TERMINAL_BACKOFF_MS,
      PreloadFailurePolicy.backoffMs(failure(httpStatusCode = 403, isRetryable = false)),
    )
  }

  @Test
  fun `a resolve that throws without a structured failure still pauses`() {
    assertEquals(
      PreloadFailurePolicy.TRANSIENT_BACKOFF_MS,
      PreloadFailurePolicy.backoffMs(null),
    )
  }

  @Test
  fun `repeated failures of the same chapter grow the pause`() {
    val rateLimited = failure(httpStatusCode = 429, retryAfterMs = 30_000L, isRetryable = true)

    assertEquals(30_000L, PreloadFailurePolicy.backoffMs(rateLimited, previousAttempts = 0))
    assertEquals(60_000L, PreloadFailurePolicy.backoffMs(rateLimited, previousAttempts = 1))
    assertEquals(120_000L, PreloadFailurePolicy.backoffMs(rateLimited, previousAttempts = 2))
  }

  @Test
  fun `the growing pause is capped`() {
    val deadLink = failure(httpStatusCode = 403, isRetryable = false)

    assertEquals(
      PreloadFailurePolicy.MAX_BACKOFF_MS,
      PreloadFailurePolicy.backoffMs(deadLink, previousAttempts = 10),
    )
  }

  @Test
  fun `transient failures keep the short pause so recovery stays fast`() {
    assertEquals(
      PreloadFailurePolicy.TRANSIENT_BACKOFF_MS,
      PreloadFailurePolicy.backoffMs(failure(), previousAttempts = 5),
    )
  }

  @Test
  fun `a broken transfer pauses a minute and grows when it repeats`() {
    assertEquals(
      PreloadFailurePolicy.DOWNLOAD_BACKOFF_MS,
      PreloadFailurePolicy.backoffMs(null, OnlinePrefetchFailureReason.DOWNLOAD, previousAttempts = 0),
    )
    assertEquals(
      PreloadFailurePolicy.DOWNLOAD_BACKOFF_MS * 2,
      PreloadFailurePolicy.backoffMs(null, OnlinePrefetchFailureReason.DOWNLOAD, previousAttempts = 1),
    )
  }

  @Test
  fun `a chapter without audio or a truncated file pauses ten minutes`() {
    assertEquals(
      PreloadFailurePolicy.CONTENT_BACKOFF_MS,
      PreloadFailurePolicy.backoffMs(null, OnlinePrefetchFailureReason.NOT_AUDIO, previousAttempts = 0),
    )
    assertEquals(
      PreloadFailurePolicy.CONTENT_BACKOFF_MS,
      PreloadFailurePolicy.backoffMs(null, OnlinePrefetchFailureReason.INCOMPLETE, previousAttempts = 0),
    )
  }

  @Test
  fun `a full prefetch budget pauses ten minutes and does not grow`() {
    assertEquals(
      PreloadFailurePolicy.QUOTA_BACKOFF_MS,
      PreloadFailurePolicy.backoffMs(null, OnlinePrefetchFailureReason.QUOTA, previousAttempts = 7),
    )
  }
}
