@file:Suppress("UnstableApiUsage")

package voice.core.playback.session

import androidx.media3.common.C
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import voice.core.cloudDrive.CloudDriveDataSourceException
import voice.core.online.OnlineStreamResolutionException
import voice.core.online.OnlineUri
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

/**
 * Preserves Media3's default weak-network retry behavior except for HTTP 429.
 * A source API 429 is waited out for the cooldown it carries and retried once,
 * so a rate limited chapter switch keeps playing; a media/CDN 429 is retried
 * once only when the server supplies a Retry-After header.
 */
internal class OnlineSourceLoadErrorHandlingPolicy(
  private val delegate: LoadErrorHandlingPolicy = DefaultLoadErrorHandlingPolicy(),
  private val onlineHls: Boolean = false,
) : LoadErrorHandlingPolicy {

  override fun getFallbackSelectionFor(
    fallbackOptions: LoadErrorHandlingPolicy.FallbackOptions,
    loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo,
  ): LoadErrorHandlingPolicy.FallbackSelection? {
    return delegate.getFallbackSelectionFor(fallbackOptions, loadErrorInfo)
  }

  override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
    return rateLimitRetryDelayMs(loadErrorInfo.exception, loadErrorInfo.errorCount)
      ?: delegate.getRetryDelayMsFor(loadErrorInfo)
  }

  override fun getMinimumLoadableRetryCount(dataType: Int): Int {
    return delegate.getMinimumLoadableRetryCount(dataType)
  }

  override fun onLoadTaskConcluded(loadTaskId: Long) {
    delegate.onLoadTaskConcluded(loadTaskId)
  }

  internal fun rateLimitRetryDelayMs(
    error: IOException,
    errorCount: Int,
  ): Long? {
    val cloudFailure = error.causes().filterIsInstance<CloudDriveDataSourceException>().firstOrNull()
    if (cloudFailure != null) return if (cloudFailure.retryable) null else C.TIME_UNSET
    val sourceFailure = error.causes().filterIsInstance<OnlineStreamResolutionException>().firstOrNull()
    if (sourceFailure != null) {
      val failure = sourceFailure.failure
      // A rate limited resolve of the chapter that is about to play must not
      // end the load: at a chapter switch the player then sits on the new
      // chapter at 0:00 and never comes back (reproduced on device: state 7 /
      // Source error, no recovery without a manual tap). Waiting out the
      // source's cooldown and retrying once spends the same single request a
      // manual tap would spend. The margin covers the few milliseconds between
      // the failure being built and this delay being scheduled, and the case
      // where the source cooldown was armed a moment later than the failure.
      if (failure.httpStatusCode == HTTP_TOO_MANY_REQUESTS && errorCount <= 1) {
        // the cooldown default must stay in sync with OnlineSourceService's
        // DEFAULT_AUDIO_RATE_LIMIT_MS, otherwise the retry lands inside it
        val cooldownMs = (failure.retryAfterMs ?: DEFAULT_SOURCE_RATE_LIMIT_COOLDOWN_MS) + RETRY_MARGIN_MS
        if (cooldownMs <= MAX_SOURCE_RATE_LIMIT_RETRY_MS) {
          return cooldownMs.coerceAtLeast(MIN_RETRY_AFTER_MS)
        }
      }
      return if (failure.isRetryable) null else C.TIME_UNSET
    }

    val response = error.causes()
      .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
      .firstOrNull { it.responseCode == HTTP_TOO_MANY_REQUESTS }
      ?: return null
    if (!onlineHls && !OnlineUri.isOnlineUri(response.dataSpec.uri.toString())) return null
    if (errorCount > 1) return C.TIME_UNSET

    return retryAfterMs(response.headerFields)
      ?.coerceAtLeast(MIN_RETRY_AFTER_MS)
      ?: C.TIME_UNSET
  }

  private fun retryAfterMs(headers: Map<String, List<String>>): Long? {
    val value = headers.entries
      .firstOrNull { it.key.equals("Retry-After", ignoreCase = true) }
      ?.value
      ?.firstOrNull()
      ?.trim()
      ?.takeIf { it.isNotEmpty() }
      ?: return null
    value.toLongOrNull()?.let { seconds ->
      return seconds.takeIf { it in 0..Long.MAX_VALUE / 1_000L }?.let(TimeUnit.SECONDS::toMillis)
    }
    val retryAt = runCatching {
      ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant()
    }.getOrNull() ?: return null
    return runCatching { Duration.between(Instant.now(), retryAt).toMillis().coerceAtLeast(0L) }.getOrNull()
  }

  private fun Throwable.causes(): Sequence<Throwable> = generateSequence(this) { it.cause }.take(MAX_CAUSE_DEPTH)

  private companion object {
    const val HTTP_TOO_MANY_REQUESTS = 429
    const val MIN_RETRY_AFTER_MS = 1_000L
    const val MAX_CAUSE_DEPTH = 16

    /** Used when a rate limited source does not say how long to wait. */
    const val DEFAULT_SOURCE_RATE_LIMIT_COOLDOWN_MS = 30_000L

    /** Covers scheduling jitter, so the retry never lands inside the cooldown. */
    const val RETRY_MARGIN_MS = 500L

    /**
     * A longer cooldown is not waited out silently: such a chapter stops like
     * before instead of leaving the player buffering for minutes on a switch.
     */
    const val MAX_SOURCE_RATE_LIMIT_RETRY_MS = 60_000L
  }
}
