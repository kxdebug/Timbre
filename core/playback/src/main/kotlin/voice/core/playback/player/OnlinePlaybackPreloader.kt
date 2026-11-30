package voice.core.playback.player

import android.os.SystemClock
import androidx.datastore.core.DataStore
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import voice.core.logging.api.Logger
import voice.core.online.OnlineChapterPrefetcher
import voice.core.online.OnlineChapterRef
import voice.core.online.OnlinePrefetchFailure
import voice.core.online.OnlinePrefetchSkip
import voice.core.online.OnlinePreloadSettings
import voice.core.online.OnlinePreloadSettingsStore
import voice.core.online.OnlineUri
import voice.core.playback.session.MediaId
import voice.core.playback.session.toMediaIdOrNull
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext
import kotlin.time.Duration.Companion.seconds

/**
 * The single place an online book spends source api calls ahead of the chapter
 * the user actually listens to. Replaces the three request paths this used to
 * have (an unconditional current chapter warm-up on entering the player, an
 * ahead prefetch of two chapters, and a five chapter duration probe) - rate
 * limited sources could not survive their combined traffic.
 *
 * The rules, configurable through [OnlinePreloadSettings]:
 * - nothing loads before playback: entering the player spends zero requests,
 * - the current chapter starts caching the next ones only after it played
 *   [OnlinePreloadSettings.triggerPercent] of itself, and only inside the last
 *   [PreloadPolicy.PRELOAD_HORIZON_MS] of the chapter,
 * - a chapter switch keeps the running chain: it stores the chapters ahead, and
 *   the next chapter needs exactly those. Only another book (or leaving online
 *   playback) cancels it; a paused chapter lets the short chain finish,
 * - at most [OnlinePreloadSettings.chapterCount] chapters after the current
 *   one are stored; the chain pauses [OnlinePreloadSettings.intervalSeconds]
 *   between two chapters so a rate limited source gets room to breathe,
 * - a failure backs off by type (rate limit, dead link, missing audio,
 *   broken transfer) and grows with repeated failures of the same chapter,
 *   instead of asking again on the next tick.
 *
 * Local and WebDav books never enter this class: their uris are not online
 * uris and the listener ignores them.
 */
internal class OnlinePlaybackPreloader(
  private val player: Player,
  private val prefetcher: OnlineChapterPrefetcher,
  @OnlinePreloadSettingsStore
  private val settingsStore: DataStore<OnlinePreloadSettings>,
  private val scope: CoroutineScope,
) : Player.Listener {

  private var tickerJob: Job? = null

  private var chainJob: Job? = null

  /**
   * Chapter key -> how often caching it failed in a row. Feeds the growing
   * backoff, so a source that keeps refusing the same chapter is not asked
   * once per interval forever.
   */
  private val failureAttempts = ConcurrentHashMap<String, Int>()

  /** No chain is started before this; a failure pauses the whole chain. */
  @Volatile
  private var chainRetryAtElapsedMs: Long = 0L

  /** Throttles the decision trace so a playing chapter does not flood the log. */
  private var lastTraceAtElapsedMs: Long = 0L

  /** Book of the running chain, so the next chapter of it keeps the chain. */
  @Volatile
  private var chainBookKey: String? = null

  /**
   * What the player is doing, mirrored for the download callback: media3
   * throws when player state is read off the playback thread, and the
   * transfer asks whether the chapter is still wanted from its io thread.
   */
  @Volatile
  private var currentChapter: OnlineChapterRef? = null

  @Volatile
  private var playableNow: Boolean = false

  override fun onMediaItemTransition(
    mediaItem: MediaItem?,
    reason: Int,
  ) {
    restart()
  }

  override fun onPlaybackStateChanged(playbackState: Int) {
    restart()
  }

  override fun onPlayWhenReadyChanged(
    playWhenReady: Boolean,
    reason: Int,
  ) {
    restart()
  }

  /**
   * One tick per second while a chapter plays. A chapter switch restarts the
   * tick but keeps a running chain: the chain stores the chapters after the
   * current one, which is exactly what the new chapter needs. Only another
   * book makes it pointless.
   */
  private fun restart() {
    // A new chapter (or a pause/resume) is a new prefetch context: the backoff
    // of the previous chain must not delay it. The per-chapter attempt counts
    // stay, so a chapter that just failed still backs off when it is retried.
    chainRetryAtElapsedMs = 0L
    val ref = currentRef()
    if (!chainStaysValid(chainBookKey, ref)) {
      chainJob?.cancel()
      chainJob = null
    }
    // The ticker is armed by the first player callback (the playlist handover
    // of the first book) and then runs for the life of the player: it never
    // returns, so nothing short of the player going away stops the prefetch.
    // Arming from a callback instead of the constructor keeps a player that
    // never plays (every unit test) free of a running coroutine.
    if (tickerJob?.isActive != true) {
      tickerJob = scope.launch {
        try {
          tickLoop()
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          Logger.w("Online preload tick failed: $e")
        }
      }
    }
  }

  private suspend fun tickLoop() {
    var lastPositionMs = C.TIME_UNSET
    var stalledTicks = 0
    while (coroutineContext.isActive) {
      delay(1.seconds)
      // An idle player (paused, ended, closed) changes nothing, and polling it
      // forever costs battery while keeping a test's coroutine alive. Ten still
      // ticks end the loop and the next player callback arms it again; audio
      // that plays moves the position every tick, so playback itself never
      // ends it - dying mid-playback is the bug this loop exists to prevent.
      val positionNow = player.currentPosition
      if (positionNow == lastPositionMs) {
        stalledTicks++
      } else {
        stalledTicks = 0
        lastPositionMs = positionNow
      }
      if (stalledTicks >= STALLED_TICKS_BEFORE_STOP) return

      // read the player fresh every tick: a tick loop that trusts a cached
      // chapter can die on a transient state and never come back
      val ref = currentRef()
      currentChapter = ref
      playableNow = ref != null && player.playWhenReady && player.playbackState == Player.STATE_READY
      if (ref == null) {
        // a switch between two items, an ad, a local book, or the player a
        // fresh process creates before anything is opened: wait for the next
        // online chapter. Never end the loop here - it starts before the first
        // play, and leaving it at the first idle tick is what made the
        // prefetch silently dead for the rest of the session.
        if (player.playWhenReady) traceIdle()
        continue
      }
      if (!chainStaysValid(chainBookKey, ref)) {
        chainJob?.cancel()
        chainJob = null
      }
      if (!playableNow) continue
      val settings = readSettings()
      if (!settings.enabled) continue
      if (chainJob?.isActive == true) continue
      if (SystemClock.elapsedRealtime() < chainRetryAtElapsedMs) continue
      val playedMs = player.currentPosition.takeUnless { it == C.TIME_UNSET } ?: 0L
      val durationMs = chapterDurationMs()
      val cachedAhead = prefetcher.cachedChaptersAhead(ref, settings.chapterCount)
      val should = PreloadPolicy.shouldStartNextPreload(
        PreloadPolicy.Input(
          settings = settings,
          playing = true,
          playedMs = playedMs,
          chapterDurationMs = durationMs,
          preloadedAheadCount = cachedAhead,
          chainRunning = false,
        ),
      )
      traceDecision(ref, settings, playedMs, durationMs, cachedAhead, should)
      if (!should) continue
      chainJob = scope.launch {
        try {
          prefetchOnce(ref)
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          Logger.w("Online preload chain failed: $e")
        }
      }
    }
  }

  /**
   * One run of the automatic cache: it decides how many chapters to store and
   * paces them, this class only owns the trigger and the backoff.
   */
  private suspend fun prefetchOnce(startRef: OnlineChapterRef) {
    val settings = readSettings()
    if (!settings.enabled) return
    Logger.i("Prefetch chain started after ${startRef.chapterId}")
    chainBookKey = bookKeyOf(startRef)
    val run = try {
      prefetcher.prefetchNext(startRef, settings.chapterCount) { stillWanted(startRef) }
    } finally {
      chainBookKey = null
    }
    val now = SystemClock.elapsedRealtime()
    val failure = run.failure
    if (failure != null) {
      onFailure(failure, now)
      return
    }
    when (run.skip) {
      // the network may turn back into wifi at any time: retry soon; a manual
      // cache job writing the chapter also finishes soon
      OnlinePrefetchSkip.METERED, OnlinePrefetchSkip.BUSY -> chainRetryAtElapsedMs = now + SKIPPED_RUN_PAUSE_MS
      // no room or no free disk: a chapter switch or a cleanup can change
      // that, but retrying every second would only burn battery
      OnlinePrefetchSkip.QUOTA, OnlinePrefetchSkip.NO_SPACE -> chainRetryAtElapsedMs = now + BLOCKED_RUN_PAUSE_MS
      // an HLS chapter has no file to store, so retrying it on every tick
      // would only resolve the source url again and again
      OnlinePrefetchSkip.HLS -> chainRetryAtElapsedMs = now + BLOCKED_RUN_PAUSE_MS
      OnlinePrefetchSkip.DISABLED,
      OnlinePrefetchSkip.NO_CHAPTER_LIST,
      OnlinePrefetchSkip.ALREADY_CACHED,
      null,
      -> Unit
    }
    if (run.stored > 0) {
      // the chapters that failed before are on the device now: their attempt
      // counts are stale and must not keep the backoff growing
      val prefix = "${startRef.source}|${startRef.bookId}|"
      failureAttempts.keys.removeAll { it.startsWith(prefix) }
    }
    // one line per run, so a user report can tell a skip from a failure
    Logger.i(
      "Prefetch run after ${startRef.chapterId}: stored=${run.stored} " +
        "skip=${run.skip ?: "-"} failure=${run.failure?.reason ?: "-"}",
    )
  }

  private fun onFailure(
    failure: OnlinePrefetchFailure,
    nowMs: Long,
  ) {
    val key = memoKey(failure.chapter)
    val attempts = failureAttempts[key] ?: 0
    val backoffMs = PreloadFailurePolicy.backoffMs(
      failure = failure.resolution,
      reason = failure.reason,
      previousAttempts = attempts,
    )
    failureAttempts[key] = attempts + 1
    trimAttempts()
    chainRetryAtElapsedMs = nowMs + backoffMs
    Logger.i(
      "Prefetch of ${failure.chapter.chapterId} paused for ${backoffMs / 1_000}s: " +
        (failure.detail ?: failure.reason.name),
    )
  }

  /**
   * True while the book of [startRef] still plays. The chain stores chapters
   * after it, so moving to the next chapter of the same book keeps them
   * wanted; leaving the book does not.
   */
  private fun stillWanted(startRef: OnlineChapterRef): Boolean {
    val current = currentChapter ?: return false
    return bookKeyOf(current) == bookKeyOf(startRef)
  }

  /**
   * Length of the current chapter. Streams without a Content-Length report
   * [C.TIME_UNSET], and a percent trigger could never fire without a length,
   * so the duration the chapter list declared when the playlist was built is
   * the fallback.
   */
  private fun chapterDurationMs(): Long {
    val measured = player.duration.takeUnless { it == C.TIME_UNSET }?.takeIf { it > 0 }
    if (measured != null) return measured
    return player.currentMediaItem?.mediaMetadata?.durationMs?.takeIf { it > 0 } ?: 0L
  }

  /** Throttled "nothing to prefetch right now" line for a bug report. */
  private fun traceIdle() {
    val now = SystemClock.elapsedRealtime()
    if (now - lastTraceAtElapsedMs < TRACE_INTERVAL_MS) return
    lastTraceAtElapsedMs = now
    Logger.d(
      "preload idle: mediaId=${player.currentMediaItem?.mediaId ?: "-"} " +
        "state=${player.playbackState} playWhenReady=${player.playWhenReady}",
    )
  }

  /**
   * One debug line every [TRACE_INTERVAL_MS] with the numbers the trigger
   * decided on. A prefetch that silently does nothing is impossible to report
   * from a user device without them.
   */
  private fun traceDecision(
    ref: OnlineChapterRef,
    settings: OnlinePreloadSettings,
    playedMs: Long,
    durationMs: Long,
    cachedAhead: Int,
    should: Boolean,
  ) {
    val now = SystemClock.elapsedRealtime()
    if (now - lastTraceAtElapsedMs < TRACE_INTERVAL_MS) return
    lastTraceAtElapsedMs = now
    Logger.d(
      "preload tick chapter=${ref.chapterId} playedMs=$playedMs durationMs=$durationMs " +
        "cachedAhead=$cachedAhead enabled=${settings.enabled} percent=${settings.triggerPercent} " +
        "count=${settings.chapterCount} should=$should",
    )
  }

  private suspend fun readSettings(): OnlinePreloadSettings {
    return OnlinePreloadSettings.coerce(settingsStore.data.first())
  }

  /** Keeps the attempt counters bounded. */
  private fun trimAttempts() {
    if (failureAttempts.size <= MAX_TRACKED_ATTEMPTS) return
    failureAttempts.clear()
  }

  private fun currentRef(): OnlineChapterRef? {
    return onlineChapterRefOf(player.currentMediaItem?.mediaId?.toMediaIdOrNull())
  }

  private fun memoKey(ref: OnlineChapterRef): String = "${ref.source}|${ref.bookId}|${ref.chapterId}"
}

/** How long the chain waits after a run that was blocked by the network. */
private const val SKIPPED_RUN_PAUSE_MS = 60_000L

/** How long the chain waits after a run that has no room or no free disk. */
private const val BLOCKED_RUN_PAUSE_MS = 10 * 60_000L

/** Upper bound for the per-chapter attempt counters. */
private const val MAX_TRACKED_ATTEMPTS = 128

/** How often the trigger inputs are written to the log while a chapter plays. */
private const val TRACE_INTERVAL_MS = 15_000L

/** Still ticks after which the loop stops; a player callback restarts it. */
private const val STALLED_TICKS_BEFORE_STOP = 10

/**
 * The online chapter a media id belongs to. A book split into marks queues
 * [MediaId.ChapterMark] items (one per part of a chapter), so both shapes name
 * the same chapter; anything else is not an online chapter.
 */
internal fun onlineChapterRefOf(mediaId: MediaId?): OnlineChapterRef? {
  val chapterId = when (mediaId) {
    is MediaId.Chapter -> mediaId.chapterId
    is MediaId.ChapterMark -> mediaId.chapterId
    else -> return null
  }
  return OnlineUri.parse(chapterId.value)
}

/** The book a chapter belongs to, for the chain lifetime decisions. */
internal fun bookKeyOf(ref: OnlineChapterRef): String = "${ref.source}|${ref.bookId}"

/**
 * A running chain stays valid while the same book plays. A chapter switch of
 * that book keeps it (it stores the chapters ahead), another book does not.
 */
internal fun chainStaysValid(
  chainBookKey: String?,
  current: OnlineChapterRef?,
): Boolean {
  if (chainBookKey == null) return false
  if (current == null) return false
  return chainBookKey == bookKeyOf(current)
}
