package voice.features.bookOverview.overview

import voice.core.data.Book
import voice.core.ui.UNKNOWN_TIME_LABEL
import voice.core.ui.formatTime

/**
 * The progress of a book shown on the shelf card.
 *
 * [Book.duration] only sums up the chapters whose duration is known. A
 * filename-only WebDAV import starts with every chapter at zero and fills the
 * durations in while the book is played, so the sum stays close to zero even
 * though the user is far into the book. Dividing the position by that sum
 * produced values like "99% after five chapters of 1650".
 *
 * As long as a chapter has no duration, the progress is therefore estimated
 * from the chapter positions instead: every chapter before the current one
 * counts as listened, plus the fraction of the current chapter when its own
 * duration is known.
 */
internal fun Book.progressFraction(): Float {
  if (chapters.isEmpty()) {
    return 0f
  }
  val hasUnknownDuration = chapters.any { it.duration <= 0L }
  if (!hasUnknownDuration) {
    return (position.toDouble() / duration.toDouble()).toFloat().coerceIn(0f, 1f)
  }
  val currentIndex = content.currentChapterIndex.coerceIn(0, chapters.lastIndex)
  val currentDuration = chapters[currentIndex].duration
  val fractionOfCurrentChapter = if (currentDuration > 0L) {
    (content.positionInChapter.toDouble() / currentDuration.toDouble()).coerceIn(0.0, 1.0)
  } else {
    0.0
  }
  return ((currentIndex + fractionOfCurrentChapter) / chapters.size).toFloat().coerceIn(0f, 1f)
}

/**
 * The remaining time of a book, or [UNKNOWN_TIME_LABEL] while its total
 * duration is incomplete. A remaining time computed from a partial sum would
 * count down from a number that is far too small.
 */
internal fun Book.remainingTimeLabel(): String {
  if (chapters.any { it.duration <= 0L }) {
    return UNKNOWN_TIME_LABEL
  }
  return formatTime(duration - position)
}
