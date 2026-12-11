package voice.core.online

import androidx.datastore.core.DataStore
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import voice.core.common.PlaybackIoGate
import voice.core.logging.api.Logger
import java.util.concurrent.ConcurrentHashMap

/** Why an automatic prefetch run did nothing. */
public enum class OnlinePrefetchSkip {
  /** The user turned automatic caching off. */
  DISABLED,

  /** The connection is metered and only Wi-Fi caching is allowed. */
  METERED,

  /** The prefetch budget is used up and nothing could be dropped. */
  QUOTA,

  /** The device is low on disk space. */
  NO_SPACE,

  /** The book has no chapter list yet. */
  NO_CHAPTER_LIST,

  /** Everything the setting asks for is already on the device. */
  ALREADY_CACHED,

  /** A cache job the user started is writing this chapter right now. */
  BUSY,

  /** The next chapter is an HLS playlist, which has no single file to store. */
  HLS,
}

/** Why one chapter could not be stored by the prefetch. */
public enum class OnlinePrefetchFailureReason {
  /** The source handed out no playable url. */
  RESOLVE,

  /** The transfer broke off (network error, timeout, rejected request). */
  DOWNLOAD,

  /** The server answered with a web page or json instead of audio. */
  NOT_AUDIO,

  /** The transfer ended before the announced length arrived. */
  INCOMPLETE,

  /** The chapter does not fit into the prefetch budget, not even alone. */
  QUOTA,
}

/** One chapter the prefetch could not store, with what the source said. */
public data class OnlinePrefetchFailure(
  val chapter: OnlineChapterRef,
  val reason: OnlinePrefetchFailureReason,
  val detail: String? = null,
  /** Set when the source refused to hand out a url for the chapter. */
  val resolution: StreamResolution.Failure? = null,
)

/** What one prefetch run did: chapters stored, or why it stopped. */
public data class OnlinePrefetchRun(
  val stored: Int = 0,
  val skip: OnlinePrefetchSkip? = null,
  val failure: OnlinePrefetchFailure? = null,
)

/**
 * What playback needs from the automatic cache: how much is already stored,
 * and a request to store the next chapters. Kept as an interface so the player
 * (and its tests) do not depend on the cache implementation.
 */
public interface OnlineChapterPrefetcher {
  public suspend fun cachedChaptersAhead(
    startRef: OnlineChapterRef,
    max: Int,
  ): Int

  /**
   * Stores up to [count] chapters after [startRef], pacing them by the user's
   * configured interval. Stops at the first failure or refused precondition.
   */
  public suspend fun prefetchNext(
    startRef: OnlineChapterRef,
    count: Int,
    stillWanted: () -> Boolean = { true },
  ): OnlinePrefetchRun

  /** Space the prefetched chapters take right now, for the settings screen. */
  public fun autoCachedBytes(): StateFlow<Long>

  /**
   * True when the whole audio of [ref] is already on the device, whether the
   * user cached it by hand or the prefetch stored it. Playback asks this to
   * skip the source request of a chapter that will play from its file anyway.
   */
  public fun isCached(ref: OnlineChapterRef): Boolean
}

/**
 * Keeps the next chapters of an online book on the device while the current
 * one plays.
 *
 * This is the automatic counterpart of the manual cache jobs: it stores whole
 * audio files, not resolved urls, so a chapter is ready without a single
 * request once playback reaches it and keeps playing offline. It shares the
 * file cache and the transfer rules with the manual jobs (see
 * [OnlineChapterDownloader]) but none of their state: it never persists a
 * request across restarts, never asks for mobile data permission with a
 * dialog, and never touches a chapter the user cached by hand - [autoIndex]
 * marks exactly the files it may drop for the storage budget.
 */
@SingleIn(AppScope::class)
@Inject
@ContributesBinding(AppScope::class)
public class OnlineAutoPrefetcher internal constructor(
  private val catalog: OnlinePlaybackCatalog,
  private val chapterStore: OnlineChapterStore,
  private val fileCache: OnlineChapterFileCache,
  @OnlineSourceStreamingClient httpClient: OkHttpClient,
  @OnlineSourceBaseUrlStore baseUrlStore: DataStore<String>,
  @OnlineSourceTokenStore tokenStore: DataStore<String>,
  private val meteredNetworkChecker: MeteredNetworkChecker,
  private val playbackIoGate: PlaybackIoGate,
  private val writeGuard: OnlineChapterWriteGuard,
  @OnlinePreloadSettingsStore private val settingsStore: DataStore<OnlinePreloadSettings>,
) : OnlineChapterPrefetcher {

  private val downloader = OnlineChapterDownloader(httpClient, baseUrlStore, tokenStore, fileCache)

  private val runGate = BookRunGate()

  override fun autoCachedBytes(): StateFlow<Long> = fileCache.autoBytesFlow()

  override fun isCached(ref: OnlineChapterRef): Boolean = fileCache.isCached(ref)

  /** How many of the chapters directly after [startRef] are already stored. */
  override suspend fun cachedChaptersAhead(
    startRef: OnlineChapterRef,
    max: Int,
  ): Int {
    if (max <= 0) return 0
    val chapters = chaptersOf(startRef) ?: return 0
    val index = chapters.indexOfFirst { it.id == startRef.chapterId }
    if (index < 0) return 0
    var count = 0
    for (chapter in chapters.drop(index + 1)) {
      if (count >= max) break
      if (!fileCache.isCached(chapterRef(startRef, chapter.id))) break
      count++
    }
    return count
  }

  /**
   * Stores up to [count] chapters after [startRef], pacing them by the
   * user's configured interval. Stops at the first failure or refused
   * precondition and reports which one, so the caller can back off instead of
   * asking again on the next tick.
   */
  override suspend fun prefetchNext(
    startRef: OnlineChapterRef,
    count: Int,
    stillWanted: () -> Boolean,
  ): OnlinePrefetchRun {
    // one run per book: the app creates a player wrapper per consumer, and all
    // of them see the same playback, so two runs would resolve the same
    // chapters twice and race for the same files
    val bookKey = "${startRef.source}|${startRef.bookId}"
    if (!runGate.tryAcquire(bookKey)) return OnlinePrefetchRun(skip = OnlinePrefetchSkip.BUSY)
    return try {
      runPrefetch(startRef, count, stillWanted)
    } finally {
      runGate.release(bookKey)
    }
  }

  private suspend fun runPrefetch(
    startRef: OnlineChapterRef,
    count: Int,
    stillWanted: () -> Boolean,
  ): OnlinePrefetchRun {
    if (count <= 0) return OnlinePrefetchRun(skip = OnlinePrefetchSkip.ALREADY_CACHED)
    var settings = readSettings()
    if (!settings.enabled) return OnlinePrefetchRun(skip = OnlinePrefetchSkip.DISABLED)
    if (settings.wifiOnly && meteredNetworkChecker.isMetered()) {
      return OnlinePrefetchRun(skip = OnlinePrefetchSkip.METERED)
    }
    val epoch = fileCache.clearEpoch(startRef.source, startRef.bookId)
    val chapters = chaptersOf(startRef) ?: return OnlinePrefetchRun(skip = OnlinePrefetchSkip.NO_CHAPTER_LIST)
    val index = chapters.indexOfFirst { it.id == startRef.chapterId }
    if (index < 0) return OnlinePrefetchRun(skip = OnlinePrefetchSkip.NO_CHAPTER_LIST)

    var stored = 0
    for (offset in 1..count) {
      if (!stillWanted() || epoch != fileCache.clearEpoch(startRef.source, startRef.bookId)) return OnlinePrefetchRun(stored = stored)
      settings = readSettings()
      if (!settings.enabled) return OnlinePrefetchRun(stored = stored, skip = OnlinePrefetchSkip.DISABLED)
      if (settings.wifiOnly &&
        meteredNetworkChecker.isMetered()
      ) {
        return OnlinePrefetchRun(stored = stored, skip = OnlinePrefetchSkip.METERED)
      }
      val budgetBytes = effectiveBudgetBytes(settings)
      val chapter = chapters.getOrNull(index + offset) ?: break
      val ref = chapterRef(startRef, chapter.id)
      if (fileCache.isCached(ref)) continue
      val free = fileCache.usableSpaceBytes()
      if (free in 1 until MIN_FREE_BYTES) return OnlinePrefetchRun(stored = stored, skip = OnlinePrefetchSkip.NO_SPACE)
      if (!makeRoom(budgetBytes)) return OnlinePrefetchRun(stored = stored, skip = OnlinePrefetchSkip.QUOTA)
      val resolution = try {
        catalog.resolveStreamDetail(ref)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Logger.w("Prefetch resolve failed for $ref: $e")
        null
      }
      val stream = (resolution as? StreamResolution.Success)?.stream
      if (stream == null || stream.url.isBlank()) {
        return OnlinePrefetchRun(
          stored = stored,
          failure = OnlinePrefetchFailure(
            chapter = ref,
            reason = OnlinePrefetchFailureReason.RESOLVE,
            detail = (resolution as? StreamResolution.Failure)?.detail,
            resolution = resolution as? StreamResolution.Failure,
          ),
        )
      }
      // an HLS chapter has no single media file to store: writing the m3u8
      // text as the chapter would make offline playback fail silently
      if (OnlineHlsStreams.isHlsUrl(stream.url)) {
        return OnlinePrefetchRun(stored = stored, skip = OnlinePrefetchSkip.HLS)
      }
      // the player owns the connection while it buffers; a stuck player must
      // not stall the prefetch forever, hence the bounded wait
      val _ = withTimeoutOrNull(PLAYBACK_GATE_WAIT_MS) {
        playbackIoGate.whilePlaybackLoads { }
      }
      settings = readSettings()
      if (!settings.enabled) return OnlinePrefetchRun(stored = stored, skip = OnlinePrefetchSkip.DISABLED)
      if (settings.wifiOnly &&
        meteredNetworkChecker.isMetered()
      ) {
        return OnlinePrefetchRun(stored = stored, skip = OnlinePrefetchSkip.METERED)
      }
      if (!stillWanted() || epoch != fileCache.clearEpoch(ref.source, ref.bookId)) return OnlinePrefetchRun(stored = stored)
      // a cache job the user started may already be writing this chapter
      if (!writeGuard.tryAcquire(ref)) {
        return OnlinePrefetchRun(stored = stored, skip = OnlinePrefetchSkip.BUSY)
      }
      val outcome = try {
        downloader.download(
          ref = ref,
          stream = stream,
          stillWanted = {
            stillWanted() && epoch == fileCache.clearEpoch(ref.source, ref.bookId)
          },
        ) { _, _ -> }
      } finally {
        writeGuard.release(ref)
      }
      when (outcome) {
        DownloadOutcome.Stored -> {
          if (epoch != fileCache.clearEpoch(ref.source, ref.bookId) || !fileCache.isCached(ref)) {
            // a clear raced the transfer: nothing was published, keep the
            // index free of a chapter that is not on the device
            fileCache.dropAuto(ref)
            return OnlinePrefetchRun(stored = stored)
          }
          val bytes = fileCache.fileFor(ref).length()
          fileCache.recordAuto(ref, bytes, System.currentTimeMillis())
          stored++
          if (!enforceBudget(budgetBytes, keep = ref)) {
            return OnlinePrefetchRun(
              stored = stored,
              failure = OnlinePrefetchFailure(ref, OnlinePrefetchFailureReason.QUOTA),
            )
          }
        }
        is DownloadOutcome.Failed -> {
          return OnlinePrefetchRun(
            stored = stored,
            failure = OnlinePrefetchFailure(
              chapter = ref,
              reason = outcome.reason.toPrefetchReason(),
              detail = outcome.detail,
            ),
          )
        }
      }
      if (offset < count) delay(settings.intervalSeconds * 1_000L)
    }
    return OnlinePrefetchRun(
      stored = stored,
      skip = if (stored == 0) OnlinePrefetchSkip.ALREADY_CACHED else null,
    )
  }

  /**
   * Drops the chapters the prefetch stored of one book (backing the cache
   * dialog's "clear prefetched" action). Chapters cached by hand stay.
   */
  public fun clearPrefetched(
    source: String,
    bookId: String,
  ): Int = fileCache.clearAuto(source, bookId)

  /** Makes room for a chapter of unknown size before downloading it. */
  internal fun makeRoom(budgetBytes: Long): Boolean {
    for (entry in AutoCacheBudget.evictions(fileCache.autoIndex.entries(), budgetBytes, keep = null)) {
      drop(entry)
    }
    return fileCache.autoIndex.totalBytes() < budgetBytes
  }

  /**
   * Drops the oldest prefetched chapters after a download until the budget is
   * met, never touching [keep]. A single chapter that does not fit on its own
   * is dropped again, so the budget stays a real limit.
   */
  internal fun enforceBudget(
    budgetBytes: Long,
    keep: OnlineChapterRef,
  ): Boolean {
    for (entry in AutoCacheBudget.evictions(fileCache.autoIndex.entries(), budgetBytes, keep)) {
      drop(entry)
    }
    if (fileCache.autoIndex.totalBytes() <= budgetBytes) return true
    // only the chapter that was just stored is left over the budget: a single
    // chapter larger than the whole limit is dropped again, so the setting
    // stays a real limit instead of a suggestion
    fileCache.dropAuto(keep)
    return false
  }

  private fun drop(entry: OnlineAutoCacheIndex.Entry) {
    fileCache.dropAuto(OnlineChapterRef(entry.source, entry.bookId, entry.chapterId))
    Logger.i("Prefetch budget: dropped chapter ${entry.chapterId} (${entry.bytes} bytes)")
  }

  private suspend fun readSettings(): OnlinePreloadSettings {
    return OnlinePreloadSettings.coerce(settingsStore.data.first())
  }

  private suspend fun chaptersOf(ref: OnlineChapterRef): List<OnlineChapter>? {
    runCatching { catalog.lookupOnlineBook(ref.source, ref.bookId) }
      .getOrNull()
      ?.chapters
      ?.takeIf { it.isNotEmpty() }
      ?.let { return it }
    return runCatching { chapterStore.chapters(OnlineBookRef(ref.source, ref.bookId).key) }
      .getOrNull()
      ?.takeIf { it.isNotEmpty() }
  }

  private fun chapterRef(
    startRef: OnlineChapterRef,
    chapterId: String,
  ): OnlineChapterRef = OnlineChapterRef(startRef.source, startRef.bookId, chapterId)

  private companion object {
    const val MB: Long = 1024L * 1024L

    /** Below this the prefetch stops spending space the app may need. */
    const val MIN_FREE_BYTES: Long = 200L * MB

    /** How long a download waits for the player to finish buffering. */
    const val PLAYBACK_GATE_WAIT_MS = 15_000L
  }
}

private fun OnlineCacheFailureReason.toPrefetchReason(): OnlinePrefetchFailureReason = when (this) {
  OnlineCacheFailureReason.RESOLVE -> OnlinePrefetchFailureReason.RESOLVE
  OnlineCacheFailureReason.DOWNLOAD -> OnlinePrefetchFailureReason.DOWNLOAD
  OnlineCacheFailureReason.NOT_AUDIO -> OnlinePrefetchFailureReason.NOT_AUDIO
  OnlineCacheFailureReason.INCOMPLETE -> OnlinePrefetchFailureReason.INCOMPLETE
}

/**
 * Lets one prefetch run per book in at a time. The app builds a player wrapper
 * per consumer while they all drive the same player, so every wrapper owns a
 * preloader and all of them ask for the same chapters at the same moment.
 */
internal class BookRunGate {

  private val running = ConcurrentHashMap<String, Boolean>()

  fun tryAcquire(key: String): Boolean = running.putIfAbsent(key, true) == null

  fun release(key: String) {
    running.remove(key)
  }
}

/**
 * The space the prefetch may take. An unlimited prefetch gets [Long.MAX_VALUE],
 * which turns every budget check into "everything fits" and keeps every
 * prefetched chapter on the device.
 */
internal fun effectiveBudgetBytes(settings: OnlinePreloadSettings): Long {
  return if (settings.cacheLimitEnabled) settings.maxCacheMb * MIB else Long.MAX_VALUE
}

private const val MIB: Long = 1024L * 1024L
