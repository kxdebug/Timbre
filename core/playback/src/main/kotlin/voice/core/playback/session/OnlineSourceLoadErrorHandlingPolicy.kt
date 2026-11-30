@file:Suppress("UnstableApiUsage")

package voice.core.playback.session

import androidx.media3.common.C
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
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
 * Source API throttling is terminal for this load; a media/CDN 429 is retried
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
    val sourceFailure = error.causes().filterIsInstance<OnlineStreamResolutionException>().firstOrNull()
    if (sourceFailure != null) {
      return if (sourceFailure.failure.isRetryable) null else C.TIME_UNSET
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
  }
}
