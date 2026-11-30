package voice.core.playback.player

import voice.core.online.OnlinePreloadSettings

/**
 * Pure decision core of the online preload state machine, kept free of player
 * and coroutine dependencies so the rules are unit testable:
 *
 * - preload only while the chapter is actually playing,
 * - only once it played [OnlinePreloadSettings.triggerPercent] of itself,
 *   so a download is not spent on a chapter the user may never reach,
 * - only inside the last [PRELOAD_HORIZON_MS] of the chapter, so a three hour
 *   chapter does not cache half an hour before it is needed,
 * - never beyond [OnlinePreloadSettings.chapterCount] cached chapters ahead.
 *
 * A started chain does not have to fit before the chapter ends: it keeps
 * running across the switch to the next chapter of the same book, which is
 * exactly what it downloaded.
 */
internal object PreloadPolicy {

  /**
   * How close to the end of the chapter prefetching may start. Long enough for
   * a slow chapter to download, short enough that the data is not fetched
   * minutes before it can be useful.
   */
  const val PRELOAD_HORIZON_MS: Long = 10 * 60_000L

  /** All durations in milliseconds; [chapterDurationMs] <= 0 means unknown. */
  public data class Input(
    val settings: OnlinePreloadSettings,
    val playing: Boolean,
    val playedMs: Long,
    val chapterDurationMs: Long,
    val preloadedAheadCount: Int,
    val chainRunning: Boolean,
  )

  public fun shouldStartNextPreload(input: Input): Boolean {
    val settings = input.settings
    if (!settings.enabled) return false
    if (!input.playing) return false
    if (input.chainRunning) return false
    if (input.preloadedAheadCount >= settings.chapterCount) return false
    val duration = input.chapterDurationMs
    // an unknown duration (<= 0) counts as "too short to preload": there is no
    // way to tell whether a download would still be needed
    if (duration <= 0L) return false
    val played = input.playedMs.coerceIn(0L, duration)
    val remaining = duration - played
    if (played * 100 < duration * settings.triggerPercent) return false
    return remaining <= PRELOAD_HORIZON_MS
  }
}
