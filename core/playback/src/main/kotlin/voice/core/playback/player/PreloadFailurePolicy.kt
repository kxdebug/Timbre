package voice.core.playback.player

import voice.core.online.OnlinePlaybackErrorKind
import voice.core.online.OnlinePrefetchFailureReason
import voice.core.online.StreamResolution

/**
 * How long a failed prefetch pauses the chain. Kept pure so the rules are
 * testable without a player.
 *
 * The chain is the only place the app caches chapters ahead of the one in
 * progress, so a failure must not be retried on the next tick (or the next
 * interval): a rate limited source would otherwise be asked again every
 * [voice.core.online.OnlinePreloadSettings.intervalSeconds] seconds, and a
 * chapter that is gone would be retried forever.
 */
internal object PreloadFailurePolicy {

  /** Never come back faster than this, even for a tiny Retry-After. */
  const val MIN_BACKOFF_MS: Long = 30_000L

  /** Used when the failure carries no usable Retry-After. */
  const val DEFAULT_BACKOFF_MS: Long = 60_000L

  /** A source that asks for a long pause must not block a whole session. */
  const val MAX_BACKOFF_MS: Long = 30 * 60_000L

  /** The chapter has no audio at all (deleted episode, wrong contract). */
  const val CONTENT_BACKOFF_MS: Long = 10 * 60_000L

  /** The access key was rejected; a quick retry cannot fix that. */
  const val AUTH_BACKOFF_MS: Long = 5 * 60_000L

  /** A dead signed link or a terminal 403: the next resolve can still work. */
  const val TERMINAL_BACKOFF_MS: Long = 5 * 60_000L

  /** Connection resets, timeouts, 5xx: a short pause is enough. */
  const val TRANSIENT_BACKOFF_MS: Long = 60_000L

  /** The transfer broke off before the chapter was complete. */
  const val DOWNLOAD_BACKOFF_MS: Long = 60_000L

  /** No room in the prefetch budget, or no free disk space. */
  const val QUOTA_BACKOFF_MS: Long = 10 * 60_000L

  /** Doublings applied on repeated failures of the same chapter. */
  private const val MAX_BACKOFF_DOUBLINGS = 5

  /**
   * Pause for [failure] (a resolve that the source explained) or for a
   * [reason] of the transfer itself. [previousAttempts] are the failures of
   * this same chapter so far: a source that keeps failing the same request is
   * not asked once per minute forever, the pause doubles up to
   * [MAX_BACKOFF_MS]. Transient network errors and a full budget do not grow:
   * the first recovers on its own, the second only changes when the user does.
   */
  fun backoffMs(
    failure: StreamResolution.Failure?,
    reason: OnlinePrefetchFailureReason? = null,
    previousAttempts: Int = 0,
  ): Long {
    val base = when (reason) {
      OnlinePrefetchFailureReason.NOT_AUDIO,
      OnlinePrefetchFailureReason.INCOMPLETE,
      -> CONTENT_BACKOFF_MS
      OnlinePrefetchFailureReason.DOWNLOAD -> DOWNLOAD_BACKOFF_MS
      OnlinePrefetchFailureReason.QUOTA -> QUOTA_BACKOFF_MS
      OnlinePrefetchFailureReason.RESOLVE,
      null,
      -> baseBackoffMs(failure)
    }
    val grows = when (reason) {
      OnlinePrefetchFailureReason.QUOTA -> false
      OnlinePrefetchFailureReason.DOWNLOAD,
      OnlinePrefetchFailureReason.NOT_AUDIO,
      OnlinePrefetchFailureReason.INCOMPLETE,
      -> previousAttempts > 0
      OnlinePrefetchFailureReason.RESOLVE,
      null,
      -> previousAttempts > 0 && failure != null && !isTransient(failure)
    }
    if (!grows) return base
    val doublings = previousAttempts.coerceIn(1, MAX_BACKOFF_DOUBLINGS)
    return (base shl doublings).coerceAtMost(MAX_BACKOFF_MS)
  }

  private fun baseBackoffMs(failure: StreamResolution.Failure?): Long = when {
    failure == null -> TRANSIENT_BACKOFF_MS
    failure.httpStatusCode == HTTP_TOO_MANY_REQUESTS -> clamp(failure.retryAfterMs ?: DEFAULT_BACKOFF_MS)
    failure.kind == OnlinePlaybackErrorKind.CONTENT -> CONTENT_BACKOFF_MS
    failure.kind == OnlinePlaybackErrorKind.AUTH -> AUTH_BACKOFF_MS
    failure.isRetryable -> TRANSIENT_BACKOFF_MS
    else -> TERMINAL_BACKOFF_MS
  }

  private fun isTransient(failure: StreamResolution.Failure): Boolean =
    failure.isRetryable && failure.httpStatusCode != HTTP_TOO_MANY_REQUESTS

  private fun clamp(value: Long): Long = value.coerceIn(MIN_BACKOFF_MS, MAX_BACKOFF_MS)

  private const val HTTP_TOO_MANY_REQUESTS = 429
}
