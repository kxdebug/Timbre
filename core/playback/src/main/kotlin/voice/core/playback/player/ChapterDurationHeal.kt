package voice.core.playback.player

import voice.core.data.Chapter
import voice.core.data.isOpenEnded
import kotlin.math.abs

/**
 * Decides whether the duration the player reports for the current chapter
 * should replace the stored one.
 *
 * The policy is deliberately a pure function: it is the only place that
 * decides a write to [Chapter.duration], so the listener stays thin and the
 * rules can be unit tested without a player or a database.
 *
 * Rules:
 * - an online chapter is never healed (handled by the caller, the catalog owns
 *   those durations);
 * - an unknown duration (0) is always filled in - this is what makes a
 *   filename-only WebDAV import self-healing;
 * - a known duration is only corrected when the stored value is clearly wrong,
 *   and only for a chapter that consists of a single whole-chapter mark: for a
 *   multi-mark chapter the player reports the length of the clip, not of the
 *   chapter, so the two numbers are not comparable.
 */
internal object ChapterDurationHeal {

  /**
   * Smallest difference treated as a real inconsistency. Below it the stored
   * duration and the player duration are considered the same value, which
   * keeps a duration from being rewritten on every playback.
   */
  const val INCONSISTENCY_THRESHOLD_MS: Long = 1_000L

  /**
   * The duration to persist for [chapter], or null when the stored duration
   * must be kept.
   */
  fun healedDurationMs(
    chapter: Chapter,
    playerDurationMs: Long,
  ): Long? {
    if (playerDurationMs <= 0L) return null
    if (chapter.duration <= 0L) return playerDurationMs
    if (chapter.duration == playerDurationMs) return null

    // A single mark covering the whole chapter is the only case where the
    // player duration describes the chapter itself.
    val mark = chapter.chapterMarks.singleOrNull() ?: return null
    if (mark.startMs != 0L || mark.isOpenEnded) return null

    val difference = abs(chapter.duration - playerDurationMs)
    return playerDurationMs.takeIf { difference >= INCONSISTENCY_THRESHOLD_MS }
  }
}
